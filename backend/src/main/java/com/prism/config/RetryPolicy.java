package com.prism.config;

/** Exponential backoff for transient upstream errors. */
public record RetryPolicy(int maxAttempts, long initialBackoffMs, double backoffMultiplier) {

    public static final RetryPolicy DEFAULT = new RetryPolicy(3, 200, 2.0);

    /** Backoff before retry number {@code retry} (1-based). */
    public long backoffMs(int retry) {
        return Math.round(initialBackoffMs * Math.pow(backoffMultiplier, retry - 1));
    }
}
