package com.prism.config;

/** Thresholds for marking a provider degraded based on its recent traffic. */
public record DegradationPolicy(double errorRateThreshold, int windowSeconds, int minSamples, long p95LatencyMs) {

    public static final DegradationPolicy DEFAULT = new DegradationPolicy(0.5, 60, 5, 5000);
}
