package com.prism.store;

import com.prism.cache.CacheEntry;
import com.prism.tenant.VirtualKey;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;

/** Persistence for keys, request logs, monthly usage and cache entries. */
public interface GatewayStore {

    /** Inserts the key if absent; existing rows (which may have been edited) are kept. */
    void seedKey(VirtualKey key);

    List<VirtualKey> loadKeys();

    void insertLog(RequestLog log);

    /** Atomically adds to the (key, month) usage record. */
    void addUsage(String virtualKey, YearMonth month, int promptTokens, int completionTokens,
                  BigDecimal costUsd, boolean cacheHit);

    /** Month-to-date spend per key, used to seed budget checks at startup. */
    Map<String, BigDecimal> monthSpend(YearMonth month);

    UsageSummary usage(String virtualKey, Instant from, Instant to);

    List<RequestLog> recentLogs(String virtualKey, int limit);

    /** Cache hits/misses per key from the request log (key == null: all keys). */
    Map<String, long[]> cacheHitsAndMisses(String virtualKey);

    long insertCacheEntry(CacheEntry entry);

    void incrementCacheHit(long id);

    void deleteCacheEntry(long id);

    void clearCache(String virtualKey);

    List<CacheEntry> loadCacheEntries(Instant now);
}
