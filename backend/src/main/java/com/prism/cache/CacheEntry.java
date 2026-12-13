package com.prism.cache;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;

/** A cached successful completion, scoped to one virtual key and one alias/model. */
public final class CacheEntry {

    private volatile long id;
    private final String virtualKey;
    private final String scope;
    private final String contextHash;
    private final String prompt;
    private final SparseVector vector;
    private final String content;
    private final String providerLabel;
    private final String model;
    private final Instant createdAt;
    private final Instant expiresAt;
    private final AtomicInteger hitCount;

    public CacheEntry(long id, String virtualKey, String scope, String contextHash, String prompt, SparseVector vector,
                      String content, String providerLabel, String model, Instant createdAt, Instant expiresAt,
                      int hitCount) {
        this.id = id;
        this.virtualKey = virtualKey;
        this.scope = scope;
        this.contextHash = contextHash;
        this.prompt = prompt;
        this.vector = vector;
        this.content = content;
        this.providerLabel = providerLabel;
        this.model = model;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
        this.hitCount = new AtomicInteger(hitCount);
    }

    public long id() { return id; }
    public void assignId(long newId) { this.id = newId; }
    public String virtualKey() { return virtualKey; }
    public String scope() { return scope; }
    public String contextHash() { return contextHash; }
    public String prompt() { return prompt; }
    public SparseVector vector() { return vector; }
    public String content() { return content; }
    public String providerLabel() { return providerLabel; }
    public String model() { return model; }
    public Instant createdAt() { return createdAt; }
    public Instant expiresAt() { return expiresAt; }
    public int hitCount() { return hitCount.get(); }
    public int incrementHits() { return hitCount.incrementAndGet(); }

    public boolean isExpired(Instant now) {
        return expiresAt != null && !now.isBefore(expiresAt);
    }
}
