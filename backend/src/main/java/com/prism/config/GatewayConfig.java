package com.prism.config;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Provider registry, aliases, auto-routing tiers, retry and timeout settings. */
public record GatewayConfig(
        List<ProviderConfig> providers,
        Map<String, AliasConfig> aliases,
        String autoAlias,
        String autoSimpleAlias,
        String autoComplexAlias,
        RetryPolicy retry,
        long upstreamTimeoutMs,
        DegradationPolicy degradation) {

    public GatewayConfig {
        providers = List.copyOf(providers);
        aliases = Map.copyOf(aliases);
    }

    public Optional<ProviderConfig> providerFor(String model) {
        return providers.stream().filter(p -> p.serves(model)).findFirst();
    }

    public Optional<ProviderConfig> provider(String name) {
        return providers.stream().filter(p -> p.name().equals(name)).findFirst();
    }
}
