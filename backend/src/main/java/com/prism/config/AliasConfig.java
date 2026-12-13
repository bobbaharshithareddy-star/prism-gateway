package com.prism.config;

import java.util.List;

/** A model alias such as {@code fast}: one primary model plus an ordered fallback chain. */
public record AliasConfig(String alias, String primary, List<String> fallbacks) {

    public AliasConfig {
        fallbacks = List.copyOf(fallbacks);
    }
}
