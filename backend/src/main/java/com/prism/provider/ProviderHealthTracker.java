package com.prism.provider;

import com.prism.config.DegradationPolicy;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/** Rolling per-provider error rate and latency, derived from real traffic. */
public final class ProviderHealthTracker {

    public record Snapshot(String provider, boolean healthy, int samples, int errors, double errorRate,
                           long avgLatencyMs, long p95LatencyMs, String lastError) {}

    private record Sample(long at, boolean ok, long latencyMs) {}

    private final DegradationPolicy policy;
    private final LongSupplier clock;
    private final Map<String, Deque<Sample>> samples = new ConcurrentHashMap<>();
    private final Map<String, String> lastErrors = new ConcurrentHashMap<>();

    public ProviderHealthTracker(DegradationPolicy policy, LongSupplier clock) {
        this.policy = policy;
        this.clock = clock;
    }

    public void record(String provider, boolean ok, long latencyMs, String error) {
        Deque<Sample> d = samples.computeIfAbsent(provider, k -> new ArrayDeque<>());
        synchronized (d) {
            d.addLast(new Sample(clock.getAsLong(), ok, latencyMs));
            prune(d);
        }
        if (!ok && error != null) {
            lastErrors.put(provider, error);
        }
    }

    /** Degraded = enough recent samples and error rate or p95 latency over the threshold. */
    public boolean isDegraded(String provider) {
        Snapshot s = snapshot(provider);
        return !s.healthy();
    }

    public Snapshot snapshot(String provider) {
        Deque<Sample> d = samples.get(provider);
        List<Sample> copy = new ArrayList<>();
        if (d != null) {
            synchronized (d) {
                prune(d);
                copy.addAll(d);
            }
        }
        int n = copy.size();
        int errors = (int) copy.stream().filter(x -> !x.ok()).count();
        double rate = n == 0 ? 0 : (double) errors / n;
        List<Long> lat = copy.stream().map(Sample::latencyMs).sorted().toList();
        long avg = n == 0 ? 0 : Math.round(lat.stream().mapToLong(Long::longValue).average().orElse(0));
        long p95 = n == 0 ? 0 : lat.get(Math.max(0, (int) Math.ceil(n * 0.95) - 1));
        boolean enough = n >= policy.minSamples();
        boolean healthy = !enough || (rate < policy.errorRateThreshold() && p95 <= policy.p95LatencyMs());
        return new Snapshot(provider, healthy, n, errors, Math.round(rate * 1000) / 1000.0, avg, p95,
                lastErrors.get(provider));
    }

    private void prune(Deque<Sample> d) {
        long cutoff = clock.getAsLong() - policy.windowSeconds() * 1000L;
        while (!d.isEmpty() && d.peekFirst().at() < cutoff) {
            d.pollFirst();
        }
    }
}
