package com.prism.provider;

import java.util.List;

/** Every model in the chain failed; carries a sanitized per-attempt summary. */
public final class AllProvidersFailedException extends Exception {

    private final List<String> failures;
    private final int retries;

    public AllProvidersFailedException(List<String> failures, int retries) {
        super("All providers failed: " + String.join("; ", failures));
        this.failures = List.copyOf(failures);
        this.retries = retries;
    }

    public List<String> failures() {
        return failures;
    }

    public int retries() {
        return retries;
    }
}
