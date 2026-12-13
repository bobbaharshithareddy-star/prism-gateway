package com.prism.metering;

import com.fasterxml.jackson.databind.JsonNode;

/** Token counts reported by the provider (never by the client). */
public record TokenUsage(int promptTokens, int completionTokens) {

    public static final TokenUsage ZERO = new TokenUsage(0, 0);

    public int total() {
        return promptTokens + completionTokens;
    }

    /** Reads an OpenAI {@code usage} object; returns null if absent or malformed. */
    public static TokenUsage fromJson(JsonNode usage) {
        if (usage == null || !usage.isObject() || !usage.has("prompt_tokens")) {
            return null;
        }
        return new TokenUsage(usage.path("prompt_tokens").asInt(0), usage.path("completion_tokens").asInt(0));
    }
}
