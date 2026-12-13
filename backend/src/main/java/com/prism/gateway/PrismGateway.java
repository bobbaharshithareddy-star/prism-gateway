package com.prism.gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.prism.budget.BudgetTracker;
import com.prism.cache.CachePolicy;
import com.prism.cache.Embedder;
import com.prism.cache.LexicalEmbedder;
import com.prism.cache.SemanticCache;
import com.prism.config.DataLoader;
import com.prism.config.GatewayConfig;
import com.prism.config.PricingTable;
import com.prism.metering.CostCalculator;
import com.prism.provider.FailoverExecutor;
import com.prism.provider.OpenAiCompatibleAdapter;
import com.prism.provider.ProviderAdapter;
import com.prism.provider.ProviderHealthTracker;
import com.prism.ratelimit.SlidingWindowRateLimiter;
import com.prism.routing.DifficultyClassifier;
import com.prism.routing.ModelCatalog;
import com.prism.store.GatewayStore;
import com.prism.tenant.KeyRegistry;
import com.prism.tenant.VirtualKey;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

/**
 * Builds and holds every gateway component from the data directory and a store. Kept free
 * of any web framework so it can be started by Spring, by tests, or by a plain main().
 */
public final class PrismGateway {

    private static final Logger LOG = Logger.getLogger(PrismGateway.class.getName());

    /** Tunables (see application.yml / environment variables). */
    public record Settings(Path dataDir, Long upstreamTimeoutMs, Duration streamIdleTimeout, Duration cacheTtl,
                           int cacheMaxEntriesPerBucket, long cacheReplayDelayMs, Map<String, String> env) {}

    public final Path dataDir;
    public final GatewayConfig config;
    public final PricingTable pricing;
    public final KeyRegistry keys;
    public final ModelCatalog catalog;
    public final DifficultyClassifier classifier;
    public final SlidingWindowRateLimiter limiter;
    public final BudgetTracker budget;
    public final SemanticCache cache;
    public final ProviderHealthTracker health;
    public final GatewayStore store;
    public final ChatGateway chat;
    public final ObjectMapper mapper;
    public final Embedder embedder;

    public PrismGateway(Settings s, GatewayStore store, ObjectMapper mapper, Clock clock) throws IOException {
        this(s, store, mapper, clock, null);
    }

    /** {@code adapterOverride} lets tests plug in a fake provider. */
    public PrismGateway(Settings s, GatewayStore store, ObjectMapper mapper, Clock clock,
                        ProviderAdapter adapterOverride) throws IOException {
        this.dataDir = s.dataDir();
        this.store = store;
        this.mapper = mapper;
        DataLoader loader = new DataLoader(mapper);
        this.pricing = loader.loadPricing(dataDir);
        this.config = loader.loadGatewayConfig(dataDir, s.env(), pricing, s.upstreamTimeoutMs());
        this.catalog = new ModelCatalog(config, pricing);

        // Seed tenants (insert-if-absent), then load the persisted keys as the source of truth.
        List<VirtualKey> seeds = loader.loadSeedKeys(dataDir, clock.instant());
        seeds.forEach(store::seedKey);
        this.keys = new KeyRegistry(store.loadKeys());

        this.budget = new BudgetTracker(clock);
        YearMonth month = budget.currentMonth();
        for (Map.Entry<String, BigDecimal> e : store.monthSpend(month).entrySet()) {
            budget.seed(e.getKey(), month, e.getValue());
        }

        this.embedder = new LexicalEmbedder();
        this.cache = new SemanticCache(store, clock, s.cacheTtl(), s.cacheMaxEntriesPerBucket());
        this.cache.loadFromStore();

        this.classifier = new DifficultyClassifier();
        this.limiter = new SlidingWindowRateLimiter(clock::millis);
        this.health = new ProviderHealthTracker(config.degradation(), clock::millis);
        ProviderAdapter adapter = adapterOverride != null ? adapterOverride
                : new OpenAiCompatibleAdapter(mapper, Duration.ofMillis(Math.min(2000, config.upstreamTimeoutMs())));
        FailoverExecutor failover = new FailoverExecutor(config.retry(), health, Thread::sleep, System::nanoTime);

        this.chat = new ChatGateway(keys, catalog, classifier, limiter, budget, new CachePolicy(embedder, mapper),
                cache, adapter, failover, new CostCalculator(pricing), store, mapper, clock,
                Duration.ofMillis(config.upstreamTimeoutMs()), s.streamIdleTimeout(), s.cacheReplayDelayMs());

        LOG.info(() -> "Prism ready: data=" + dataDir + ", providers=" + config.providers() + ", aliases="
                + config.aliases().keySet() + ", keys=" + keys.all().size() + ", upstream timeout="
                + config.upstreamTimeoutMs() + "ms");
    }
}
