package com.prism.cache;

import com.prism.store.GatewayStore;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Per-tenant semantic response cache.
 *
 * <p>Isolation: entries live in buckets keyed by (virtual key, alias/model). A lookup only
 * ever scans its own bucket, so another tenant's response can never be returned.
 * Matching: same context hash AND cosine(prompt vectors) &gt;= the key's threshold; the best
 * scoring entry wins. Eviction: TTL (default 24 h) plus a per-bucket cap (oldest out first).
 * Persistence: entries are written to the store and reloaded on startup.
 */
public final class SemanticCache {

    public record Match(CacheEntry entry, double similarity) {}

    private final Map<String, CopyOnWriteArrayList<CacheEntry>> buckets = new ConcurrentHashMap<>();
    private final GatewayStore store;
    private final Clock clock;
    private final Duration ttl;
    private final int maxEntriesPerBucket;

    public SemanticCache(GatewayStore store, Clock clock, Duration ttl, int maxEntriesPerBucket) {
        this.store = store;
        this.clock = clock;
        this.ttl = ttl;
        this.maxEntriesPerBucket = maxEntriesPerBucket;
    }

    public void loadFromStore() {
        for (CacheEntry e : store.loadCacheEntries(clock.instant())) {
            bucket(e.virtualKey(), e.scope()).add(e);
        }
    }

    public Optional<Match> lookup(String virtualKey, String scope, CacheKey key, double threshold) {
        CopyOnWriteArrayList<CacheEntry> bucket = buckets.get(bucketId(virtualKey, scope));
        if (bucket == null) {
            return Optional.empty();
        }
        Instant now = clock.instant();
        CacheEntry best = null;
        double bestSim = -1;
        for (CacheEntry e : bucket) {
            if (e.isExpired(now)) {
                if (bucket.remove(e)) {
                    store.deleteCacheEntry(e.id());
                }
                continue;
            }
            if (!e.contextHash().equals(key.contextHash())) {
                continue;
            }
            double sim = e.vector().cosine(key.vector());
            if (sim > bestSim) {
                bestSim = sim;
                best = e;
            }
        }
        if (best == null || bestSim < threshold) {
            return Optional.empty();
        }
        best.incrementHits();
        store.incrementCacheHit(best.id());
        return Optional.of(new Match(best, bestSim));
    }

    public void put(String virtualKey, String scope, CacheKey key, String content, String providerLabel, String model) {
        Instant now = clock.instant();
        CacheEntry entry = new CacheEntry(0, virtualKey, scope, key.contextHash(), key.prompt(), key.vector(),
                content, providerLabel, model, now, now.plus(ttl), 0);
        entry.assignId(store.insertCacheEntry(entry));
        CopyOnWriteArrayList<CacheEntry> bucket = bucket(virtualKey, scope);
        bucket.add(entry);
        while (bucket.size() > maxEntriesPerBucket) {
            CacheEntry oldest = bucket.get(0);
            if (bucket.remove(oldest)) {
                store.deleteCacheEntry(oldest.id());
            }
        }
    }

    public int clear(String virtualKey) {
        int removed = 0;
        for (Map.Entry<String, CopyOnWriteArrayList<CacheEntry>> b : buckets.entrySet()) {
            if (virtualKey == null || b.getKey().startsWith(virtualKey + "|")) {
                removed += b.getValue().size();
                b.getValue().clear();
            }
        }
        store.clearCache(virtualKey);
        return removed;
    }

    public int size(String virtualKey) {
        return buckets.entrySet().stream()
                .filter(b -> virtualKey == null || b.getKey().startsWith(virtualKey + "|"))
                .mapToInt(b -> b.getValue().size()).sum();
    }

    public List<CacheEntry> entries(String virtualKey) {
        return buckets.entrySet().stream()
                .filter(b -> virtualKey == null || b.getKey().startsWith(virtualKey + "|"))
                .flatMap(b -> b.getValue().stream()).toList();
    }

    private CopyOnWriteArrayList<CacheEntry> bucket(String virtualKey, String scope) {
        return buckets.computeIfAbsent(bucketId(virtualKey, scope), k -> new CopyOnWriteArrayList<>());
    }

    private static String bucketId(String virtualKey, String scope) {
        return virtualKey + "|" + scope;
    }
}
