package com.prism.cache;

/**
 * Turns prompt text into a vector for similarity search. The shipped implementation is
 * {@link LexicalEmbedder} (offline, deterministic); an embeddings-API or local-model
 * implementation can be dropped in behind this interface.
 */
public interface Embedder {

    SparseVector embed(String text);

    String name();
}
