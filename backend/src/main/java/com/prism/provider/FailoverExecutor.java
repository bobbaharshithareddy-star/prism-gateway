package com.prism.provider;

import com.prism.config.RetryPolicy;
import com.prism.routing.ModelTarget;
import java.util.ArrayList;
import java.util.List;
import java.util.function.LongSupplier;

/**
 * Walks a route's chain (primary, then fallbacks in order).
 *
 * <ul>
 *   <li>RETRYABLE errors are retried on the same model with exponential backoff, up to
 *       {@code maxAttempts} attempts. A provider that is currently degraded gets one attempt
 *       only, so an outage costs one fast failure rather than a full backoff cycle.</li>
 *   <li>FAILOVER errors (down, 429, timeout, refused) move to the next model immediately.</li>
 *   <li>CLIENT errors stop: the request is bad and no other provider will accept it.</li>
 * </ul>
 *
 * The primary is always tried first, so traffic returns to it as soon as it recovers.
 */
public final class FailoverExecutor {

    @FunctionalInterface
    public interface Attempt<T> {
        T call(ModelTarget target) throws ProviderException;
    }

    @FunctionalInterface
    public interface Sleeper {
        void sleep(long ms) throws InterruptedException;
    }

    public record Outcome<T>(T value, ModelTarget target, boolean fallback, int retries,
                             long upstreamLatencyMs, List<String> failures) {}

    private final RetryPolicy retry;
    private final ProviderHealthTracker health;
    private final Sleeper sleeper;
    private final LongSupplier nanoClock;

    public FailoverExecutor(RetryPolicy retry, ProviderHealthTracker health, Sleeper sleeper, LongSupplier nanoClock) {
        this.retry = retry;
        this.health = health;
        this.sleeper = sleeper;
        this.nanoClock = nanoClock;
    }

    public <T> Outcome<T> execute(List<ModelTarget> chain, Attempt<T> attempt)
            throws AllProvidersFailedException, ProviderException {
        List<String> failures = new ArrayList<>();
        int retries = 0;
        for (int i = 0; i < chain.size(); i++) {
            ModelTarget target = chain.get(i);
            int maxAttempts = health.isDegraded(target.provider().name()) ? 1 : Math.max(1, retry.maxAttempts());
            for (int a = 1; a <= maxAttempts; a++) {
                long start = nanoClock.getAsLong();
                try {
                    T value = attempt.call(target);
                    long ms = (nanoClock.getAsLong() - start) / 1_000_000;
                    health.record(target.provider().name(), true, ms, null);
                    return new Outcome<>(value, target, i > 0, retries, ms, failures);
                } catch (ProviderException e) {
                    long ms = (nanoClock.getAsLong() - start) / 1_000_000;
                    if (e.kind() == ProviderException.Kind.CLIENT) {
                        health.record(target.provider().name(), true, ms, null); // provider is fine
                        throw e;
                    }
                    health.record(target.provider().name(), false, ms, e.getMessage());
                    failures.add(target.label() + ": " + e.getMessage());
                    if (e.kind() == ProviderException.Kind.FAILOVER || a == maxAttempts) {
                        break;
                    }
                    retries++;
                    sleep(retry.backoffMs(a));
                }
            }
        }
        throw new AllProvidersFailedException(failures, retries);
    }

    private void sleep(long ms) {
        try {
            sleeper.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
