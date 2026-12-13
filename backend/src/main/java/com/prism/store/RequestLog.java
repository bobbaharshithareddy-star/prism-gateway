package com.prism.store;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * One row per data-plane request, including rejections. Prompt and response bodies are
 * deliberately NOT stored here (privacy); see README "Request logs".
 */
public record RequestLog(
        String requestId,
        String virtualKey,
        String team,
        String requestedModel,
        String resolvedProvider,
        String resolvedModel,
        String status,
        int httpStatus,
        int promptTokens,
        int completionTokens,
        BigDecimal costUsd,
        String cache,
        boolean fallback,
        String routeReason,
        int retries,
        long latencyMs,
        long upstreamLatencyMs,
        boolean stream,
        String error,
        Instant createdAt) {}
