package com.prism.routing;

import com.prism.config.AliasConfig;
import com.prism.config.GatewayConfig;
import com.prism.config.PricingTable;
import com.prism.config.ProviderConfig;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;

/** Resolves what a caller asked for (alias or concrete model) into an upstream chain. */
public final class ModelCatalog {

    private final GatewayConfig config;
    private final PricingTable pricing;

    public ModelCatalog(GatewayConfig config, PricingTable pricing) {
        this.config = config;
        this.pricing = pricing;
        validate();
    }

    public boolean isAuto(String requested) {
        return config.autoAlias() != null && config.autoAlias().equals(requested);
    }

    public boolean isKnown(String requested) {
        return isAuto(requested) || resolve(requested).isPresent();
    }

    /** Resolves {@code fast}/{@code smart} or a concrete model name. Not for {@code auto}. */
    public Optional<ResolvedRoute> resolve(String requested) {
        if (requested == null) {
            return Optional.empty();
        }
        AliasConfig alias = config.aliases().get(requested);
        if (alias != null) {
            List<ModelTarget> chain = new ArrayList<>();
            target(alias.primary()).ifPresent(chain::add);
            alias.fallbacks().forEach(m -> target(m).ifPresent(chain::add));
            return chain.isEmpty() ? Optional.empty() : Optional.of(new ResolvedRoute(requested, chain));
        }
        // A concrete model is served by exactly the provider that owns it, with no fallback.
        return target(requested).map(t -> new ResolvedRoute(requested, List.of(t)));
    }

    public String tierFor(boolean complex) {
        return complex ? config.autoComplexAlias() : config.autoSimpleAlias();
    }

    public List<String> publicModelNames() {
        TreeSet<String> names = new TreeSet<>(config.aliases().keySet());
        if (config.autoAlias() != null) {
            names.add(config.autoAlias());
        }
        config.providers().forEach(p -> names.addAll(p.models()));
        return List.copyOf(names);
    }

    private Optional<ModelTarget> target(String model) {
        if (!pricing.contains(model)) {
            return Optional.empty(); // never route to a model we cannot meter
        }
        return config.providerFor(model).map(p -> new ModelTarget(p, model));
    }

    private void validate() {
        for (AliasConfig a : config.aliases().values()) {
            List<String> all = new ArrayList<>(a.fallbacks());
            all.add(0, a.primary());
            for (String m : all) {
                if (!pricing.contains(m)) {
                    throw new IllegalStateException("Alias '" + a.alias() + "' references unpriced model " + m);
                }
                if (config.providerFor(m).isEmpty()) {
                    throw new IllegalStateException("Alias '" + a.alias() + "' references model " + m
                            + " that no provider serves");
                }
            }
        }
        for (String tier : List.of(config.autoSimpleAlias(), config.autoComplexAlias())) {
            if (tier != null && !config.aliases().containsKey(tier)) {
                throw new IllegalStateException("auto tier '" + tier + "' is not an alias");
            }
        }
        for (ProviderConfig p : config.providers()) {
            if (p.models().isEmpty()) {
                throw new IllegalStateException("Provider " + p.name() + " serves no models");
            }
        }
    }
}
