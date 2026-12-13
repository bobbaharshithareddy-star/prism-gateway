package com.prism.cache;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Decides whether a request may use the cache and builds its {@link CacheKey}.
 *
 * <p>Multi-turn choice: the last user message is matched semantically; the system prompt,
 * all earlier turns and output-affecting parameters (temperature, max_tokens, tools...) must
 * match exactly (SHA-256). So a paraphrased follow-up only hits inside the same conversation.
 *
 * <p>Not cacheable: time-sensitive prompts ("current", "today", "latest"...), non-text
 * content, requests with no user message, and prompts with no content words.
 */
public final class CachePolicy {

    private static final Pattern TIME_SENSITIVE = Pattern.compile(
            "\\b(current|currently|right now|today|tonight|tomorrow|yesterday|latest|at the moment"
                    + "|this (week|month|morning)|real[- ]?time|live status|as of now)\\b",
            Pattern.CASE_INSENSITIVE);

    /** Request fields that do not change the answer and are excluded from the context hash. */
    private static final Set<String> NEUTRAL_FIELDS = Set.of("model", "messages", "stream", "stream_options", "user");

    private final Embedder embedder;
    private final ObjectMapper mapper;

    public CachePolicy(Embedder embedder, ObjectMapper mapper) {
        this.embedder = embedder;
        this.mapper = mapper;
    }

    public Optional<CacheKey> keyFor(ObjectNode body) {
        JsonNode messages = body.path("messages");
        if (!messages.isArray() || messages.isEmpty()) {
            return Optional.empty();
        }
        int lastUser = -1;
        for (int i = messages.size() - 1; i >= 0; i--) {
            if ("user".equals(messages.get(i).path("role").asText())) {
                lastUser = i;
                break;
            }
        }
        if (lastUser < 0 || !messages.get(lastUser).path("content").isTextual()) {
            return Optional.empty();
        }
        String prompt = messages.get(lastUser).path("content").asText();
        if (TIME_SENSITIVE.matcher(prompt).find()) {
            return Optional.empty();
        }
        SparseVector vector = embedder.embed(prompt);
        if (vector.isEmpty()) {
            return Optional.empty();
        }
        ObjectNode context = mapper.createObjectNode();
        ArrayNode others = context.putArray("messages");
        for (int i = 0; i < messages.size(); i++) {
            if (i != lastUser) {
                others.add(messages.get(i));
            }
        }
        for (Iterator<Map.Entry<String, JsonNode>> it = body.fields(); it.hasNext(); ) {
            Map.Entry<String, JsonNode> f = it.next();
            if (!NEUTRAL_FIELDS.contains(f.getKey())) {
                context.set(f.getKey(), f.getValue());
            }
        }
        return Optional.of(new CacheKey(sha256(context.toString()), prompt, vector));
    }

    static String sha256(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
