package com.prism.config;

import java.util.List;

/**
 * An upstream provider. {@code apiKey} is a gateway secret: it is sent upstream only and
 * must never appear in responses, logs or errors, which is why {@link #toString()} masks it.
 */
public record ProviderConfig(String name, String baseUrl, String apiKey, List<String> models) {

    public ProviderConfig {
        models = List.copyOf(models);
    }

    public boolean serves(String model) {
        return models.contains(model);
    }

    @Override
    public String toString() {
        return "ProviderConfig[name=" + name + ", baseUrl=" + baseUrl + ", apiKey=****, models=" + models + "]";
    }
}
