package com.prism.ratelimit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class SlidingWindowRateLimiterTest {

    @Test
    void neverOverAdmitsUnderConcurrency() throws Exception {
        SlidingWindowRateLimiter limiter = new SlidingWindowRateLimiter();
        int threads = 64;
        AtomicInteger admitted = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);
        List<Thread> all = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            Thread t = Thread.ofPlatform().start(() -> {
                try {
                    start.await();
                } catch (InterruptedException e) {
                    return;
                }
                if (limiter.tryAcquire("free", 10) == 0) {
                    admitted.incrementAndGet();
                }
            });
            all.add(t);
        }
        start.countDown();
        for (Thread t : all) {
            t.join();
        }
        assertEquals(10, admitted.get());
    }

    @Test
    void windowSlidesAndReportsWait() {
        AtomicLong now = new AtomicLong(1_000_000);
        SlidingWindowRateLimiter limiter = new SlidingWindowRateLimiter(now::get);
        for (int i = 0; i < 3; i++) {
            assertEquals(0, limiter.tryAcquire("k", 3));
            now.addAndGet(1000);
        }
        long wait = limiter.tryAcquire("k", 3);
        assertTrue(wait > 0 && wait <= 60_000, "should report time until the oldest request leaves");
        now.addAndGet(wait);
        assertEquals(0, limiter.tryAcquire("k", 3), "a slot frees up once the oldest request ages out");
    }

    @Test
    void keysAreIndependent() {
        SlidingWindowRateLimiter limiter = new SlidingWindowRateLimiter();
        assertEquals(0, limiter.tryAcquire("a", 1));
        assertTrue(limiter.tryAcquire("a", 1) > 0);
        assertEquals(0, limiter.tryAcquire("b", 1));
    }
}
