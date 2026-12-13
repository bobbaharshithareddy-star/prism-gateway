package com.prism.cache;

/**
 * What a request is matched on: the last user message (semantically) plus an exact hash of
 * everything else that shapes the answer (system prompt, earlier turns, sampling params).
 */
public record CacheKey(String contextHash, String prompt, SparseVector vector) {}
