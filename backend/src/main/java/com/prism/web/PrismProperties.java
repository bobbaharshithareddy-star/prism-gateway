package com.prism.web;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Settings under {@code prism.*} in application.yml (each has an env-var override). */
@ConfigurationProperties(prefix = "prism")
public record PrismProperties(
        String dataDir,
        String adminToken,
        Long upstreamTimeoutMs,
        long streamIdleTimeoutMs,
        long cacheTtlHours,
        int cacheMaxEntriesPerKey,
        long cacheReplayDelayMs,
        List<String> corsOrigins) {}
