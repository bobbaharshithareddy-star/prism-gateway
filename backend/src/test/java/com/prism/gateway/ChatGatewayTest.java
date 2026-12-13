package com.prism.gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.prism.store.RequestLog;
import com.prism.support.CapturingSink;
import com.prism.support.TestGateway;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** End-to-end behaviour of the data plane against an in-process fake provider. */
class ChatGatewayTest {

    static final String SEARCH = "prism-sk-search-1a2b3c";
    static final String RESEARCH = "prism-sk-research-4d5e6f";
    static final String FREE = "prism-sk-free-7g8h9i";
    static final String BUDGET = "prism-sk-budget-demo-0j1k2l";

    private TestGateway t;

    @BeforeEach
    void setUp() throws Exception {
        t = new TestGateway();
    }

    private RequestLog lastLog() {
        return t.store.logs.get(t.store.logs.size() - 1);
    }

    @Test
    void returnsOpenAiBodyAndHeaderContract() throws Exception {
        CapturingSink r = t.send(SEARCH, "fast", "What is a message queue?");
        assertEquals(200, r.status);
        assertEquals("alpha/alpha-small", r.header(PrismHeaders.PROVIDER));
        assertEquals("miss", r.header(PrismHeaders.CACHE));
        assertEquals("false", r.header(PrismHeaders.FALLBACK));
        assertEquals("0.0000135", r.header(PrismHeaders.COST)); // 10*0.15 + 20*0.60 per 1M
        assertEquals("chat.completion", r.json().path("object").asText());
        assertEquals(20, r.json().path("usage").path("completion_tokens").asInt());
        RequestLog log = lastLog();
        assertEquals("ok", log.status());
        assertEquals("alpha", log.resolvedProvider());
        assertEquals(new BigDecimal("0.0000135"), log.costUsd().stripTrailingZeros());
    }

    @Test
    void rejectionsAreDistinctAndLogged() throws Exception {
        assertEquals(401, t.send("nope", "fast", "hi").status);
        assertEquals("rejected_auth", lastLog().status());

        CapturingSink unknown = t.send(SEARCH, "no-such-model-xyz", "hi");
        assertEquals(404, unknown.status);
        assertEquals("not_found_error", unknown.json().path("error").path("type").asText());

        CapturingSink notAllowed = t.send(SEARCH, "smart", "hi");
        assertEquals(403, notAllowed.status);
        assertEquals("model_not_allowed", notAllowed.json().path("error").path("type").asText());
        assertEquals("rejected_allowlist", lastLog().status());

        CapturingSink malformed = t.sendRaw("Bearer " + SEARCH, "{\"model\":\"fast\",\"messages\":[]}");
        assertEquals(400, malformed.status);
        assertEquals("invalid_request_error", malformed.json().path("error").path("type").asText());
    }

    @Test
    void budgetDemoKeyAllowsOneRequestThenRejects() throws Exception {
        assertEquals(200, t.send(BUDGET, "fast", "first request").status);
        CapturingSink second = t.send(BUDGET, "fast", "second request");
        assertEquals(402, second.status);
        assertEquals("budget_exceeded", second.json().path("error").path("type").asText());
        assertEquals("rejected_budget", lastLog().status());
    }

    @Test
    void rateLimitRejectsWithRetryAfter() throws Exception {
        for (int i = 0; i < 10; i++) {
            assertEquals(200, t.send(FREE, "fast", "distinct prompt number " + i + " about queues").status);
        }
        CapturingSink limited = t.send(FREE, "fast", "one more about databases");
        assertEquals(429, limited.status);
        assertEquals("rate_limit_exceeded", limited.json().path("error").path("type").asText());
        assertNotNull(limited.header("Retry-After"));
    }

    @Test
    void semanticCacheHitCostsNothingAndIsScopedPerKey() throws Exception {
        t.send(SEARCH, "fast", "How do I reset my password on the dashboard?");
        CapturingSink hit = t.send(SEARCH, "fast", "What are the steps to reset my dashboard password?");
        assertEquals("hit", hit.header(PrismHeaders.CACHE));
        assertEquals("0", hit.header(PrismHeaders.COST));
        assertEquals("cache_hit", lastLog().status());
        assertNull(lastLog().resolvedProvider());

        CapturingSink otherTenant = t.send(FREE, "fast", "How do I reset my password on the dashboard?");
        assertEquals("miss", otherTenant.header(PrismHeaders.CACHE), "cache must not leak across tenants");
    }

    @Test
    void failsOverToBetaAndBack() throws Exception {
        t.provider.failProvider("alpha", 503);
        CapturingSink r = t.send(RESEARCH, "fast", "failover please");
        assertEquals(200, r.status);
        assertEquals("beta/beta-small", r.header(PrismHeaders.PROVIDER));
        assertEquals("true", r.header(PrismHeaders.FALLBACK));
        assertTrue(lastLog().fallback());

        t.provider.heal("alpha");
        assertEquals("alpha/alpha-small", t.send(RESEARCH, "fast", "back to primary").header(PrismHeaders.PROVIDER));
    }

    @Test
    void allProvidersDownIsA502() throws Exception {
        t.provider.failProvider("alpha", 503);
        t.provider.failProvider("beta", 503);
        CapturingSink r = t.send(RESEARCH, "fast", "anyone there?");
        assertEquals(502, r.status);
        assertEquals("upstream_error", r.json().path("error").path("type").asText());
        assertTrue(!r.json().toString().contains("mock-key"), "provider secrets must never leak");
    }

    @Test
    void autoRoutesByDifficultyAndLogsTheReason() throws Exception {
        CapturingSink proof = t.send(RESEARCH, "auto", "Prove that the square root of 2 is irrational.");
        assertEquals("alpha/alpha-large", proof.header(PrismHeaders.PROVIDER));
        assertEquals("smart", proof.header(PrismHeaders.ROUTE));
        assertTrue(lastLog().routeReason().startsWith("smart"));

        CapturingSink lookup = t.send(RESEARCH, "auto", "Here is the roster: Monday - Priya, Tuesday - Chen. "
                + "Who is on call this Tuesday?");
        assertEquals("alpha/alpha-small", lookup.header(PrismHeaders.PROVIDER));
        assertTrue(lastLog().routeReason().startsWith("fast"));
    }

    @Test
    void streamingPassesChunksThroughAndIsMetered() throws Exception {
        CapturingSink r = t.send(RESEARCH, "fast", "stream this", true);
        assertTrue(r.streamed);
        assertEquals("alpha/alpha-small", r.header(PrismHeaders.PROVIDER));
        assertTrue(r.stream.toString().trim().endsWith("data: [DONE]"));
        RequestLog log = lastLog();
        assertEquals("ok", log.status());
        assertEquals(20, log.completionTokens());
        assertEquals(new BigDecimal("0.0000135"), log.costUsd().stripTrailingZeros());
    }

    @Test
    void accountingIsExactUnderConcurrency() throws Exception {
        int n = 100;
        List<Future<CapturingSink>> futures = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(16)) {
            for (int i = 0; i < n; i++) {
                int id = i;
                futures.add(pool.submit(() -> t.send(RESEARCH, "fast", "concurrent request " + id)));
            }
        }
        BigDecimal headerSum = BigDecimal.ZERO;
        for (Future<CapturingSink> f : futures) {
            CapturingSink s = f.get();
            assertEquals(200, s.status);
            headerSum = headerSum.add(new BigDecimal(s.header(PrismHeaders.COST)));
        }
        BigDecimal expected = new BigDecimal("0.0000135").multiply(BigDecimal.valueOf(n));
        assertEquals(0, expected.compareTo(headerSum));
        assertEquals(0, expected.compareTo(t.gateway.budget.spent(RESEARCH)), "budget counter lost an update");
        assertEquals(n, t.store.logs.size());
    }

    @Test
    void cacheEntryIsSavedBeforeTheResponseIsSent() throws Exception {
        // Regression: a client that sends a paraphrase the instant it gets a reply must hit.
        int[] entriesWhenReplying = {-1};
        CapturingSink sink = new CapturingSink() {
            @Override
            public void sendJson(int status, java.util.Map<String, String> headers, byte[] body) {
                entriesWhenReplying[0] = t.gateway.cache.size(SEARCH);
                super.sendJson(status, headers, body);
            }
        };
        String body = "{\"model\":\"fast\",\"messages\":[{\"role\":\"user\",\"content\":"
                + "\"What is the refund policy for annual plans?\"}]}";
        t.gateway.chat.handle("Bearer " + SEARCH, body.getBytes(java.nio.charset.StandardCharsets.UTF_8), sink);
        assertEquals(1, entriesWhenReplying[0]);
        assertEquals("hit", t.send(SEARCH, "fast", "If I bought an annual plan, can I get my money back?")
                .header(PrismHeaders.CACHE));
    }
}
