package com.prism.store;

/** Hits and misses for one key (or all keys when key is null), from the request log. */
public record CacheStats(String key, long hits, long misses, double hitRate, int entries) {

    public static CacheStats of(String key, long hits, long misses, int entries) {
        long n = hits + misses;
        double rate = n == 0 ? 0 : Math.round(10000.0 * hits / n) / 10000.0;
        return new CacheStats(key, hits, misses, rate, entries);
    }
}
