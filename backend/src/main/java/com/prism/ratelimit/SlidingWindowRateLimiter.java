package com.prism.ratelimit;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Exact sliding-window-log limiter (requests per rolling 60 s), one window per key.
 *
 * <p>Check and admit happen inside one critical section per key, so concurrent requests
 * cannot both see "9 of 10 used" and both get in (no read-then-write race). Keys never
 * contend with each other. State is in memory, so it is per gateway instance.
 */
public final class SlidingWindowRateLimiter {

    private static final long WINDOW_MS = 60_000;

    private final Map<String, Deque<Long>> windows = new ConcurrentHashMap<>();
    private final LongSupplier clock;

    public SlidingWindowRateLimiter() {
        this(System::currentTimeMillis);
    }

    public SlidingWindowRateLimiter(LongSupplier clock) {
        this.clock = clock;
    }

    /** Admits the request and returns 0, or returns the ms until a slot frees up. */
    public long tryAcquire(String key, int limitPerMinute) {
        Deque<Long> window = windows.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (window) {
            long now = clock.getAsLong();
            while (!window.isEmpty() && window.peekFirst() <= now - WINDOW_MS) {
                window.pollFirst();
            }
            if (window.size() >= limitPerMinute) {
                return Math.max(1, window.peekFirst() + WINDOW_MS - now);
            }
            window.addLast(now);
            return 0;
        }
    }

    /** Requests admitted for this key in the current window. */
    public int inWindow(String key) {
        Deque<Long> window = windows.get(key);
        if (window == null) {
            return 0;
        }
        synchronized (window) {
            long now = clock.getAsLong();
            return (int) window.stream().filter(t -> t > now - WINDOW_MS).count();
        }
    }
}
