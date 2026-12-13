package com.prism.tenant;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Set;

/** A tenant, identified by its virtual key. */
public record VirtualKey(
        String virtualKey,
        String team,
        BigDecimal monthlyBudgetUsd,
        int requestsPerMinute,
        int tokensPerMinute,
        Set<String> modelAllowlist,
        boolean cacheEnabled,
        double similarityThreshold,
        String status,
        Instant createdAt) {

    public VirtualKey {
        modelAllowlist = Set.copyOf(modelAllowlist);
    }

    public boolean isActive() {
        return "active".equalsIgnoreCase(status);
    }

    public boolean allows(String model) {
        return modelAllowlist.contains(model);
    }
}
