package com.prism.cache;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.prism.support.InMemoryGatewayStore;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SemanticCacheTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final CachePolicy policy = new CachePolicy(new LexicalEmbedder(), mapper);
    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-07-01T00:00:00Z"));
    private SemanticCache cache;

    @BeforeEach
    void setUp() {
        Clock clock = new Clock() {
            @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public Instant instant() { return now.get(); }
        };
        cache = new SemanticCache(new InMemoryGatewayStore(), clock, Duration.ofHours(1), 100);
    }

    private ObjectNode body(String prompt) {
        ObjectNode b = mapper.createObjectNode().put("model", "fast");
        b.putArray("messages").addObject().put("role", "user").put("content", prompt);
        return b;
    }

    private CacheKey key(String prompt) {
        return policy.keyFor(body(prompt)).orElseThrow();
    }

    private void store(String tenant, String prompt) {
        cache.put(tenant, "fast", key(prompt), "cached answer", "alpha/alpha-small", "alpha-small");
    }

    @Test
    void paraphrasePairAHitsAndNearMissDoesNot() {
        store("t1", "How do I reset my password on the dashboard?");
        assertTrue(cache.lookup("t1", "fast", key("What are the steps to reset my dashboard password?"), 0.92)
                .isPresent(), "req_cache_a2 should hit");
        assertFalse(cache.lookup("t1", "fast", key("How do I reset my two-factor authentication on the dashboard?"),
                0.85).isPresent(), "req_cache_a3 must not hit");
    }

    @Test
    void paraphrasePairBHits() {
        store("t1", "What is the refund policy for annual plans?");
        assertTrue(cache.lookup("t1", "fast", key("If I bought an annual plan, can I get my money back?"), 0.92)
                .isPresent());
    }

    @Test
    void neverLeaksAcrossTenantsOrAliases() {
        store("t1", "How do I reset my password on the dashboard?");
        CacheKey same = key("How do I reset my password on the dashboard?");
        assertTrue(cache.lookup("t1", "fast", same, 0.9).isPresent());
        assertFalse(cache.lookup("t2", "fast", same, 0.0).isPresent(), "other tenant must miss even at threshold 0");
        assertFalse(cache.lookup("t1", "smart", same, 0.0).isPresent(), "other alias must miss");
    }

    @Test
    void unrelatedPromptMisses() {
        store("t1", "What is a load balancer?");
        assertFalse(cache.lookup("t1", "fast", key("Compare TCP and UDP for game servers."), 0.85).isPresent());
    }

    @Test
    void differentConversationContextMisses() {
        ObjectNode a = body("What happens when the pool is exhausted?");
        ((com.fasterxml.jackson.databind.node.ArrayNode) a.get("messages")).insertObject(0)
                .put("role", "user").put("content", "What is connection pooling?");
        ObjectNode b = body("What happens when the pool is exhausted?");
        ((com.fasterxml.jackson.databind.node.ArrayNode) b.get("messages")).insertObject(0)
                .put("role", "user").put("content", "What is thread pooling?");
        cache.put("t1", "fast", policy.keyFor(a).orElseThrow(), "x", "alpha/alpha-small", "alpha-small");
        assertFalse(cache.lookup("t1", "fast", policy.keyFor(b).orElseThrow(), 0.5).isPresent());
        assertTrue(cache.lookup("t1", "fast", policy.keyFor(a).orElseThrow(), 0.99).isPresent());
    }

    @Test
    void timeSensitivePromptsAreNotCacheable() {
        assertTrue(policy.keyFor(body("What is the current status of the payments service?")).isEmpty());
    }

    @Test
    void entriesExpire() {
        store("t1", "What is a message queue?");
        now.set(now.get().plus(Duration.ofHours(2)));
        assertFalse(cache.lookup("t1", "fast", key("What is a message queue?"), 0.9).isPresent());
        assertEquals(0, cache.size("t1"));
    }
}
