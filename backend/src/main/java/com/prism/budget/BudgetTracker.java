package com.prism.budget;

import com.prism.tenant.VirtualKey;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Month-to-date spend per key (calendar month, UTC). The check is an O(1) map read; the
 * increment is an atomic merge, so concurrent requests are always both counted.
 * Seeded from the database at startup, so it survives restarts.
 *
 * <p>Admission rule: a request is admitted while spend &lt; budget. Requests admitted
 * concurrently (and streams, whose cost is only known at the end) can push spend past the
 * budget by at most their own cost; the next request after that is rejected.
 */
public final class BudgetTracker {

    private final Map<String, BigDecimal> spend = new ConcurrentHashMap<>();
    private final Clock clock;

    public BudgetTracker(Clock clock) {
        this.clock = clock;
    }

    public YearMonth currentMonth() {
        return YearMonth.now(clock.withZone(ZoneOffset.UTC));
    }

    public void seed(String virtualKey, YearMonth month, BigDecimal amount) {
        spend.put(slot(virtualKey, month), amount);
    }

    public boolean isExhausted(VirtualKey key) {
        return spent(key.virtualKey()).compareTo(key.monthlyBudgetUsd()) >= 0;
    }

    public void record(String virtualKey, BigDecimal cost) {
        if (cost != null && cost.signum() > 0) {
            spend.merge(slot(virtualKey, currentMonth()), cost, BigDecimal::add);
        }
    }

    public BigDecimal spent(String virtualKey) {
        return spend.getOrDefault(slot(virtualKey, currentMonth()), BigDecimal.ZERO);
    }

    private static String slot(String key, YearMonth month) {
        return key + "|" + month;
    }
}
