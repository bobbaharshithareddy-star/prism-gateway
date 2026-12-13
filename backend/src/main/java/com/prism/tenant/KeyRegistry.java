package com.prism.tenant;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** In-memory view of the persisted virtual keys, used on the hot path. */
public final class KeyRegistry {

    private final Map<String, VirtualKey> keys = new ConcurrentHashMap<>();

    public KeyRegistry(Collection<VirtualKey> initial) {
        initial.forEach(k -> keys.put(k.virtualKey(), k));
    }

    /** Returns the key only if it exists and is active. */
    public Optional<VirtualKey> authenticate(String bearerToken) {
        if (bearerToken == null || bearerToken.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(keys.get(bearerToken.trim())).filter(VirtualKey::isActive);
    }

    public Optional<VirtualKey> find(String virtualKey) {
        return Optional.ofNullable(keys.get(virtualKey));
    }

    public List<VirtualKey> all() {
        return keys.values().stream().sorted((a, b) -> a.team().compareTo(b.team())).toList();
    }

    /** Masks an untrusted token for logging, e.g. {@code defi…(26)}. */
    public static String mask(String token) {
        if (token == null || token.isBlank()) {
            return "(none)";
        }
        String t = token.trim();
        return (t.length() <= 4 ? t : t.substring(0, 4)) + "…(" + t.length() + ")";
    }
}
