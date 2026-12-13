package com.prism.gateway;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.prism.cache.CacheEntry;
import com.prism.config.ProviderConfig;
import com.prism.metering.CostCalculator;
import com.prism.provider.ProviderHealthTracker;
import com.prism.routing.RouteDecision;
import com.prism.routing.RoutingEval;
import com.prism.store.CacheStats;
import com.prism.store.RequestLog;
import com.prism.store.UsageSummary;
import com.prism.tenant.VirtualKey;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Read-side and operator actions behind the /admin API (framework-free). */
public final class AdminService {

    private static final Set<String> EVAL_FILES = Set.of("routing_eval.jsonl", "routing_eval_holdout.jsonl");

    private final PrismGateway g;
    private final Clock clock;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

    public AdminService(PrismGateway gateway, Clock clock) {
        this.g = gateway;
        this.clock = clock;
    }

    /** Window parsing: ISO dates (to is inclusive) or ISO instants; default = this calendar month. */
    public Instant[] window(String from, String to) {
        Instant start = from == null || from.isBlank()
                ? YearMonth.now(clock.withZone(ZoneOffset.UTC)).atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC)
                : parse(from, false);
        Instant end = to == null || to.isBlank() ? clock.instant().plusSeconds(1) : parse(to, true);
        return new Instant[] {start, end};
    }

    private static Instant parse(String s, boolean endOfDay) {
        try {
            LocalDate d = LocalDate.parse(s);
            return (endOfDay ? d.plusDays(1) : d).atStartOfDay().toInstant(ZoneOffset.UTC);
        } catch (DateTimeParseException e) {
            return Instant.parse(s);
        }
    }

    public UsageSummary usage(String key, String from, String to) {
        Instant[] w = window(from, to);
        return g.store.usage(key, w[0], w[1]);
    }

    public List<UsageSummary> usageAll(String from, String to) {
        Instant[] w = window(from, to);
        return g.keys.all().stream().map(k -> g.store.usage(k.virtualKey(), w[0], w[1])).toList();
    }

    public List<RequestLog> logs(String key, int limit) {
        return g.store.recentLogs(blankToNull(key), Math.max(1, Math.min(limit, 500)));
    }

    public Map<String, Object> cacheStats(String key) {
        Map<String, long[]> raw = g.store.cacheHitsAndMisses(blankToNull(key));
        List<CacheStats> perKey = new ArrayList<>();
        long hits = 0;
        long misses = 0;
        for (Map.Entry<String, long[]> e : raw.entrySet()) {
            if (g.keys.find(e.getKey()).isEmpty()) {
                continue; // rejected_auth rows carry a masked token, not a tenant
            }
            perKey.add(CacheStats.of(e.getKey(), e.getValue()[0], e.getValue()[1], g.cache.size(e.getKey())));
            hits += e.getValue()[0];
            misses += e.getValue()[1];
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("overall", CacheStats.of(blankToNull(key), hits, misses, g.cache.size(blankToNull(key))));
        out.put("per_key", perKey);
        out.put("embedder", g.embedder.name());
        return out;
    }

    public List<Map<String, Object>> cacheEntries(String key) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (CacheEntry e : g.cache.entries(blankToNull(key))) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", e.id());
            m.put("virtual_key", e.virtualKey());
            m.put("scope", e.scope());
            m.put("prompt", e.prompt());
            m.put("provider", e.providerLabel());
            m.put("hit_count", e.hitCount());
            m.put("created_at", e.createdAt());
            m.put("expires_at", e.expiresAt());
            out.add(m);
        }
        return out;
    }

    public int clearCache(String key) {
        return g.cache.clear(blankToNull(key));
    }

    public List<Map<String, Object>> keys() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (VirtualKey k : g.keys.all()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("virtual_key", k.virtualKey());
            m.put("team", k.team());
            m.put("status", k.status());
            m.put("monthly_budget_usd", k.monthlyBudgetUsd());
            m.put("spent_this_month_usd", CostCalculator.format(g.budget.spent(k.virtualKey())));
            m.put("budget_exhausted", g.budget.isExhausted(k));
            m.put("requests_per_minute", k.requestsPerMinute());
            m.put("requests_in_current_window", g.limiter.inWindow(k.virtualKey()));
            m.put("model_allowlist", k.modelAllowlist());
            m.put("semantic_cache_enabled", k.cacheEnabled());
            m.put("similarity_threshold", k.cacheEnabled() ? k.similarityThreshold() : null);
            m.put("created_at", k.createdAt());
            out.add(m);
        }
        return out;
    }

    /** Provider registry with health; never includes api keys. */
    public List<Map<String, Object>> providers() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (ProviderConfig p : g.config.providers()) {
            ProviderHealthTracker.Snapshot s = g.health.snapshot(p.name());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", p.name());
            m.put("base_url", p.baseUrl());
            m.put("models", p.models());
            m.put("healthy", s.healthy());
            m.put("samples", s.samples());
            m.put("errors", s.errors());
            m.put("error_rate", s.errorRate());
            m.put("avg_latency_ms", s.avgLatencyMs());
            m.put("p95_latency_ms", s.p95LatencyMs());
            m.put("last_error", s.lastError());
            m.put("window_seconds", g.config.degradation().windowSeconds());
            out.add(m);
        }
        return out;
    }

    public Map<String, Object> models() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("aliases", g.config.aliases());
        m.put("auto", Map.of("alias", String.valueOf(g.config.autoAlias()), "simple", g.config.autoSimpleAlias(),
                "complex", g.config.autoComplexAlias()));
        m.put("pricing_per_1m_usd", g.pricing.all());
        m.put("retry", g.config.retry());
        m.put("upstream_timeout_ms", g.config.upstreamTimeoutMs());
        return m;
    }

    public Map<String, Object> classify(String prompt) {
        RouteDecision d = g.classifier.classify(prompt);
        String tier = g.catalog.tierFor(d.complex());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("tier", tier);
        m.put("score", d.score());
        m.put("threshold", d.threshold());
        m.put("signals", d.signals());
        m.put("reason", d.reason(tier));
        return m;
    }

    public RoutingEval.Report routingEval(String file) throws IOException {
        String name = file == null || file.isBlank() ? "routing_eval.jsonl" : file;
        if (!EVAL_FILES.contains(name)) {
            throw new IllegalArgumentException("file must be one of " + EVAL_FILES);
        }
        Path p = g.dataDir.resolve(name);
        if (!Files.isRegularFile(p)) {
            throw new IllegalArgumentException("not found: " + name);
        }
        return new RoutingEval(g.classifier).run(p);
    }

    /**
     * Demo helper: forwards a failure-injection config to a mock provider's
     * {@code POST /admin/config} (only meaningful for the bundled mock providers).
     */
    public String injectFault(String providerName, ObjectNode body) throws IOException, InterruptedException {
        ProviderConfig p = g.config.provider(providerName)
                .orElseThrow(() -> new IllegalArgumentException("unknown provider " + providerName));
        String base = p.baseUrl().replaceAll("/+$", "").replaceAll("/v1$", "");
        HttpRequest req = HttpRequest.newBuilder(URI.create(base + "/admin/config"))
                .timeout(Duration.ofSeconds(3))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() != 200) {
            throw new IOException("provider admin endpoint returned " + resp.statusCode());
        }
        return resp.body();
    }

    public String providerFaultConfig(String providerName) throws IOException, InterruptedException {
        ProviderConfig p = g.config.provider(providerName)
                .orElseThrow(() -> new IllegalArgumentException("unknown provider " + providerName));
        String base = p.baseUrl().replaceAll("/+$", "").replaceAll("/v1$", "");
        HttpRequest req = HttpRequest.newBuilder(URI.create(base + "/admin/config"))
                .timeout(Duration.ofSeconds(3)).GET().build();
        return http.send(req, HttpResponse.BodyHandlers.ofString()).body();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
