package com.prism.provider;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.prism.config.DegradationPolicy;
import com.prism.config.ProviderConfig;
import com.prism.config.RetryPolicy;
import com.prism.routing.ModelTarget;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class FailoverExecutorTest {

    private final ModelTarget alpha = new ModelTarget(new ProviderConfig("alpha", "http://a", "k", List.of("alpha-small")),
            "alpha-small");
    private final ModelTarget beta = new ModelTarget(new ProviderConfig("beta", "http://b", "k", List.of("beta-small")),
            "beta-small");
    private final List<Long> sleeps = new ArrayList<>();
    private final FailoverExecutor executor = new FailoverExecutor(new RetryPolicy(3, 200, 2.0),
            new ProviderHealthTracker(DegradationPolicy.DEFAULT, System::currentTimeMillis), sleeps::add,
            System::nanoTime);

    @Test
    void retriesTransientErrorsWithExponentialBackoff() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        FailoverExecutor.Outcome<String> o = executor.execute(List.of(alpha, beta), t -> {
            if (calls.incrementAndGet() < 3) {
                throw ProviderException.fromStatus(500);
            }
            return t.label();
        });
        assertEquals("alpha/alpha-small", o.value());
        assertEquals(2, o.retries());
        assertFalse(o.fallback());
        assertEquals(List.of(200L, 400L), sleeps);
    }

    @Test
    void failsOverImmediatelyWhenProviderIsDown() throws Exception {
        FailoverExecutor.Outcome<String> o = executor.execute(List.of(alpha, beta), t -> {
            if (t == alpha) {
                throw ProviderException.fromStatus(503);
            }
            return t.label();
        });
        assertEquals("beta/beta-small", o.value());
        assertTrue(o.fallback());
        assertTrue(sleeps.isEmpty(), "no backoff before failing over from a down provider");
    }

    @Test
    void clientErrorsAreNotRetriedOrFailedOver() {
        AtomicInteger calls = new AtomicInteger();
        ProviderException e = assertThrows(ProviderException.class, () -> executor.execute(List.of(alpha, beta), t -> {
            calls.incrementAndGet();
            throw ProviderException.fromStatus(400);
        }));
        assertEquals(ProviderException.Kind.CLIENT, e.kind());
        assertEquals(1, calls.get());
    }

    @Test
    void reportsEveryFailureWhenAllProvidersFail() {
        AllProvidersFailedException e = assertThrows(AllProvidersFailedException.class,
                () -> executor.execute(List.of(alpha, beta), t -> {
                    throw ProviderException.fromStatus(503);
                }));
        assertEquals(2, e.failures().size());
        assertTrue(e.failures().get(0).startsWith("alpha/alpha-small"));
    }
}
