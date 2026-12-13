package com.prism.store;

import java.math.BigDecimal;

/**
 * Totals for one key over a window. {@code requests}, tokens and cost cover successful
 * requests (status ok or cache_hit); rejections and upstream errors are counted separately.
 */
public record UsageSummary(
        String key,
        String team,
        String from,
        String to,
        long requests,
        long promptTokens,
        long completionTokens,
        BigDecimal costUsd,
        long cacheHits,
        long rejected,
        long errors) {}
