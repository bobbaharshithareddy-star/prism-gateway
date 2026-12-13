package com.prism.config;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/** USD prices per 1M tokens, loaded from data/model_pricing.json. */
public final class PricingTable {

    public record ModelPrice(String model, BigDecimal inputPer1m, BigDecimal outputPer1m) {}

    private final Map<String, ModelPrice> prices;

    public PricingTable(Map<String, ModelPrice> prices) {
        this.prices = new TreeMap<>(prices);
    }

    public Optional<ModelPrice> find(String model) {
        return Optional.ofNullable(prices.get(model));
    }

    public boolean contains(String model) {
        return prices.containsKey(model);
    }

    public Collection<ModelPrice> all() {
        return prices.values();
    }
}
