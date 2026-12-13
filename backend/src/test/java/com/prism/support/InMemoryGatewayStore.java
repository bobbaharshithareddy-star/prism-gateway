package com.prism.support;

import com.prism.cache.CacheEntry;
import com.prism.store.GatewayStore;
import com.prism.store.RequestLog;
import com.prism.store.UsageSummary;
import com.prism.tenant.VirtualKey;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

/** Thread-safe in-memory {@link GatewayStore} for tests. */
public final class InMemoryGatewayStore implements GatewayStore {

    private final Map<String, VirtualKey> keys = new ConcurrentHashMap<>();
    public final List<RequestLog> logs = new CopyOnWriteArrayList<>();
    private final Map<String, BigDecimal> monthly = new ConcurrentHashMap<>();
    private final Map<Long, CacheEntry> cache = new ConcurrentHashMap<>();
    private final AtomicLong ids = new AtomicLong();

    @Override
    public void seedKey(VirtualKey key) {
        keys.putIfAbsent(key.virtualKey(), key);
    }

    @Override
    public List<VirtualKey> loadKeys() {
        return new ArrayList<>(keys.values());
    }

    @Override
    public void insertLog(RequestLog log) {
        logs.add(log);
    }

    @Override
    public void addUsage(String key, YearMonth month, int pt, int ct, BigDecimal cost, boolean hit) {
        monthly.merge(key + "|" + month, cost, BigDecimal::add);
    }

    @Override
    public Map<String, BigDecimal> monthSpend(YearMonth month) {
        Map<String, BigDecimal> out = new LinkedHashMap<>();
        monthly.forEach((k, v) -> {
            if (k.endsWith("|" + month)) {
                out.put(k.substring(0, k.indexOf('|')), v);
            }
        });
        return out;
    }

    @Override
    public UsageSummary usage(String key, Instant from, Instant to) {
        long req = 0, pt = 0, ct = 0, hits = 0, rej = 0, err = 0;
        BigDecimal cost = BigDecimal.ZERO;
        String team = null;
        for (RequestLog l : logs) {
            if (!key.equals(l.virtualKey()) || l.createdAt().isBefore(from) || !l.createdAt().isBefore(to)) {
                continue;
            }
            team = l.team();
            boolean ok = l.status().equals("ok") || l.status().equals("cache_hit");
            if (ok) {
                req++;
                pt += l.promptTokens();
                ct += l.completionTokens();
            }
            cost = cost.add(l.costUsd());
            hits += "hit".equals(l.cache()) ? 1 : 0;
            rej += l.status().startsWith("rejected") ? 1 : 0;
            err += l.status().equals("upstream_error") || l.status().equals("stream_error") ? 1 : 0;
        }
        return new UsageSummary(key, team, from.toString(), to.toString(), req, pt, ct, cost.stripTrailingZeros(),
                hits, rej, err);
    }

    @Override
    public List<RequestLog> recentLogs(String key, int limit) {
        return logs.stream().filter(l -> key == null || key.equals(l.virtualKey()))
                .sorted(Comparator.comparing(RequestLog::createdAt).reversed()).limit(limit).toList();
    }

    @Override
    public Map<String, long[]> cacheHitsAndMisses(String key) {
        Map<String, long[]> out = new LinkedHashMap<>();
        for (RequestLog l : logs) {
            if (l.virtualKey() == null || (key != null && !key.equals(l.virtualKey()))) {
                continue;
            }
            long[] c = out.computeIfAbsent(l.virtualKey(), k -> new long[2]);
            if ("hit".equals(l.cache())) {
                c[0]++;
            } else if ("miss".equals(l.cache())) {
                c[1]++;
            }
        }
        return out;
    }

    @Override
    public long insertCacheEntry(CacheEntry entry) {
        long id = ids.incrementAndGet();
        cache.put(id, entry);
        return id;
    }

    @Override
    public void incrementCacheHit(long id) {
    }

    @Override
    public void deleteCacheEntry(long id) {
        cache.remove(id);
    }

    @Override
    public void clearCache(String key) {
        cache.values().removeIf(e -> key == null || key.equals(e.virtualKey()));
    }

    @Override
    public List<CacheEntry> loadCacheEntries(Instant now) {
        return new ArrayList<>(cache.values());
    }
}
