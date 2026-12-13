package com.prism.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prism.tenant.VirtualKey;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Loads the provided data files: pricing, seed tenants and gateway configuration. */
public final class DataLoader {

    public static final String PRICING_FILE = "model_pricing.json";
    public static final String SEED_KEYS_FILE = "seed_keys.json";
    public static final String CONFIG_FILE = "gateway_config.json";
    public static final String SAMPLE_CONFIG_FILE = "gateway_config.sample.json";

    private final ObjectMapper mapper;

    public DataLoader(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    /** Finds the data directory: the configured path, else ./data, else ../data. */
    public static Path resolveDataDir(String configured) {
        List<String> candidates = new ArrayList<>();
        if (configured != null && !configured.isBlank()) {
            candidates.add(configured);
        }
        candidates.add("data");
        candidates.add("../data");
        for (String c : candidates) {
            Path p = Path.of(c).toAbsolutePath().normalize();
            if (Files.isRegularFile(p.resolve(PRICING_FILE))) {
                return p;
            }
        }
        throw new IllegalStateException("Cannot find data directory with " + PRICING_FILE + " (tried " + candidates
                + "). Set PRISM_DATA_DIR.");
    }

    public PricingTable loadPricing(Path dataDir) throws IOException {
        JsonNode root = mapper.readTree(dataDir.resolve(PRICING_FILE).toFile());
        Map<String, PricingTable.ModelPrice> prices = new LinkedHashMap<>();
        root.fields().forEachRemaining(e -> {
            if (e.getKey().startsWith("_")) {
                return;
            }
            JsonNode v = e.getValue();
            prices.put(e.getKey(), new PricingTable.ModelPrice(e.getKey(),
                    v.path("input_per_1m").decimalValue().stripTrailingZeros(),
                    v.path("output_per_1m").decimalValue().stripTrailingZeros()));
        });
        return new PricingTable(prices);
    }

    public List<VirtualKey> loadSeedKeys(Path dataDir, Instant now) throws IOException {
        JsonNode root = mapper.readTree(dataDir.resolve(SEED_KEYS_FILE).toFile());
        List<VirtualKey> keys = new ArrayList<>();
        for (JsonNode t : root.path("tenants")) {
            Set<String> allow = new LinkedHashSet<>();
            t.path("model_allowlist").forEach(m -> allow.add(m.asText()));
            JsonNode cache = t.path("semantic_cache");
            keys.add(new VirtualKey(
                    t.path("virtual_key").asText(),
                    t.path("team").asText(),
                    t.path("monthly_budget_usd").decimalValue().stripTrailingZeros(),
                    t.path("rate_limit").path("requests_per_minute").asInt(60),
                    t.path("rate_limit").path("tokens_per_minute").asInt(0),
                    allow,
                    cache.path("enabled").asBoolean(false),
                    cache.path("similarity_threshold").asDouble(0.9),
                    t.path("status").asText("active"),
                    now));
        }
        return keys;
    }

    /**
     * Loads gateway_config.json (or the sample) and applies environment overrides
     * PRISM_PROVIDER_&lt;NAME&gt;_BASE_URL / _API_KEY, so Docker can point at other hosts and real
     * secrets never need to be committed.
     */
    public GatewayConfig loadGatewayConfig(Path dataDir, Map<String, String> env, PricingTable pricing,
                                           Long timeoutOverrideMs) throws IOException {
        Path file = dataDir.resolve(CONFIG_FILE);
        if (!Files.isRegularFile(file)) {
            file = dataDir.resolve(SAMPLE_CONFIG_FILE);
        }
        JsonNode root = mapper.readTree(file.toFile());

        List<ProviderConfig> providers = new ArrayList<>();
        for (JsonNode p : root.path("providers")) {
            String name = p.path("name").asText();
            String prefix = "PRISM_PROVIDER_" + name.toUpperCase(Locale.ROOT).replace('-', '_') + "_";
            List<String> models = new ArrayList<>();
            p.path("models").forEach(m -> models.add(m.asText()));
            if (models.isEmpty()) {
                // Sample config has no model list: the mocks serve "<name>-small" and "<name>-large".
                pricing.all().stream().map(PricingTable.ModelPrice::model)
                        .filter(m -> m.startsWith(name + "-")).forEach(models::add);
            }
            providers.add(new ProviderConfig(name,
                    env.getOrDefault(prefix + "BASE_URL", p.path("base_url").asText()),
                    env.getOrDefault(prefix + "API_KEY", p.path("api_key").asText()),
                    models));
        }

        Map<String, AliasConfig> aliases = new LinkedHashMap<>();
        String autoAlias = null;
        String simple = null;
        String complex = null;
        for (var it = root.path("model_aliases").fields(); it.hasNext(); ) {
            var e = it.next();
            JsonNode a = e.getValue();
            if (a.has("route_by_difficulty")) {
                autoAlias = e.getKey();
                simple = a.path("route_by_difficulty").path("simple").asText();
                complex = a.path("route_by_difficulty").path("complex").asText();
                continue;
            }
            List<String> fallbacks = new ArrayList<>();
            a.path("fallbacks").forEach(f -> fallbacks.add(f.asText()));
            aliases.put(e.getKey(), new AliasConfig(e.getKey(), a.path("primary").asText(), fallbacks));
        }

        JsonNode r = root.path("retry");
        RetryPolicy retry = r.isMissingNode() ? RetryPolicy.DEFAULT : new RetryPolicy(
                r.path("max_attempts").asInt(3), r.path("initial_backoff_ms").asLong(200),
                r.path("backoff_multiplier").asDouble(2.0));
        JsonNode d = root.path("degradation");
        DegradationPolicy degradation = d.isMissingNode() ? DegradationPolicy.DEFAULT : new DegradationPolicy(
                d.path("error_rate_threshold").asDouble(0.5), d.path("window_seconds").asInt(60),
                d.path("min_samples").asInt(5), d.path("p95_latency_ms").asLong(5000));
        long timeout = timeoutOverrideMs != null ? timeoutOverrideMs : root.path("upstream_timeout_ms").asLong(2000);

        return new GatewayConfig(providers, aliases, autoAlias, simple, complex, retry, timeout, degradation);
    }
}
