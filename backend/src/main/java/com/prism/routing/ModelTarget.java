package com.prism.routing;

import com.prism.config.ProviderConfig;

/** One concrete upstream: a provider plus one of its models. */
public record ModelTarget(ProviderConfig provider, String model) {

    /** e.g. {@code alpha/alpha-small}; used for the x-prism-provider header. */
    public String label() {
        return provider.name() + "/" + model;
    }

    @Override
    public String toString() {
        return label();
    }
}
