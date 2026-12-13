package com.prism.cache;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

/** L2-normalised sparse vector (term -> weight). */
public final class SparseVector {

    private final Map<String, Double> weights;

    public SparseVector(Map<String, Double> raw) {
        double norm = Math.sqrt(raw.values().stream().mapToDouble(w -> w * w).sum());
        Map<String, Double> m = new TreeMap<>();
        if (norm > 0) {
            raw.forEach((k, v) -> m.put(k, v / norm));
        }
        this.weights = Collections.unmodifiableMap(m);
    }

    public boolean isEmpty() {
        return weights.isEmpty();
    }

    public Map<String, Double> weights() {
        return weights;
    }

    public double cosine(SparseVector other) {
        Map<String, Double> small = weights.size() <= other.weights.size() ? weights : other.weights;
        Map<String, Double> big = small == weights ? other.weights : weights;
        double dot = 0;
        for (Map.Entry<String, Double> e : small.entrySet()) {
            Double w = big.get(e.getKey());
            if (w != null) {
                dot += e.getValue() * w;
            }
        }
        return dot;
    }

    /** Storage form: "term:weight term:weight". */
    public String serialize() {
        StringBuilder sb = new StringBuilder();
        weights.forEach((k, v) -> sb.append(sb.isEmpty() ? "" : " ").append(k).append(':').append(String.format("%.6f", v)));
        return sb.toString();
    }

    public static SparseVector parse(String s) {
        Map<String, Double> m = new LinkedHashMap<>();
        if (s != null && !s.isBlank()) {
            for (String part : s.trim().split(" ")) {
                int i = part.lastIndexOf(':');
                m.put(part.substring(0, i), Double.parseDouble(part.substring(i + 1)));
            }
        }
        return new SparseVector(m);
    }
}
