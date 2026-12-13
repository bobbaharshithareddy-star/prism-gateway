package com.prism.store;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.prism.cache.CacheEntry;
import com.prism.cache.SparseVector;
import com.prism.tenant.VirtualKey;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Runs the real SQL against H2 in PostgreSQL mode. */
class JdbcGatewayStoreTest {

    private JdbcGatewayStore store;

    @BeforeEach
    void setUp() {
        JdbcDataSource ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:t" + System.nanoTime() + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        store = new JdbcGatewayStore(ds);
        store.initSchema();
    }

    @Test
    void seedsKeysOnceAndLoadsThem() {
        VirtualKey k = new VirtualKey("vk-1", "team", new BigDecimal("5"), 10, 100, Set.of("fast"), true, 0.85,
                "active", Instant.parse("2026-07-01T00:00:00Z"));
        store.seedKey(k);
        store.seedKey(k);
        List<VirtualKey> keys = store.loadKeys();
        assertEquals(1, keys.size());
        assertEquals(Set.of("fast"), keys.get(0).modelAllowlist());
        assertEquals(0, new BigDecimal("5").compareTo(keys.get(0).monthlyBudgetUsd()));
    }

    @Test
    void usageTotalsComeFromTheLog() {
        Instant now = Instant.now();
        store.insertLog(log("r1", "ok", 10, 20, "0.0000135", "miss", now));
        store.insertLog(log("r2", "cache_hit", 0, 0, "0", "hit", now));
        store.insertLog(log("r3", "rejected_rate_limit", 0, 0, "0", "skip", now));
        UsageSummary u = store.usage("vk-1", now.minusSeconds(60), now.plusSeconds(60));
        assertEquals(2, u.requests());
        assertEquals(10, u.promptTokens());
        assertEquals(20, u.completionTokens());
        assertEquals(0, new BigDecimal("0.0000135").compareTo(u.costUsd()));
        assertEquals(1, u.cacheHits());
        assertEquals(1, u.rejected());
        assertEquals(3, store.recentLogs("vk-1", 10).size());
        assertEquals(1, store.cacheHitsAndMisses(null).get("vk-1")[0]);
    }

    @Test
    void monthlyUsageIncrementsAreAtomic() throws Exception {
        YearMonth m = YearMonth.of(2026, 7);
        List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            threads.add(Thread.ofPlatform().start(() -> store.addUsage("vk-1", m, 1, 2, new BigDecimal("0.001"), false)));
        }
        for (Thread t : threads) {
            t.join();
        }
        Map<String, BigDecimal> spend = store.monthSpend(m);
        assertEquals(0, new BigDecimal("0.020").compareTo(spend.get("vk-1")));
    }

    @Test
    void cacheEntriesRoundTripAndExpire() {
        Instant now = Instant.now();
        CacheEntry live = new CacheEntry(0, "vk-1", "fast", "h", "prompt", new SparseVector(Map.of("reset", 1.0)),
                "answer", "alpha/alpha-small", "alpha-small", now, now.plusSeconds(3600), 0);
        CacheEntry dead = new CacheEntry(0, "vk-1", "fast", "h", "old", new SparseVector(Map.of("old", 1.0)),
                "answer", "alpha/alpha-small", "alpha-small", now, now.minusSeconds(1), 0);
        long id = store.insertCacheEntry(live);
        store.insertCacheEntry(dead);
        store.incrementCacheHit(id);
        List<CacheEntry> loaded = store.loadCacheEntries(now);
        assertEquals(1, loaded.size());
        assertEquals(1, loaded.get(0).hitCount());
        assertEquals(1.0, loaded.get(0).vector().cosine(new SparseVector(Map.of("reset", 1.0))), 1e-6);
        store.clearCache("vk-1");
        assertFalse(!store.loadCacheEntries(now).isEmpty());
    }

    private static RequestLog log(String id, String status, int pt, int ct, String cost, String cache, Instant at) {
        return new RequestLog(id, "vk-1", "team", "fast", "alpha", "alpha-small", status, 200, pt, ct,
                new BigDecimal(cost), cache, false, null, 0, 5, 3, false, null, at);
    }
}
