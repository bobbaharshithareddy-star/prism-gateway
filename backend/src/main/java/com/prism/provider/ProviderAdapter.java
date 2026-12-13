package com.prism.provider;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.prism.routing.ModelTarget;
import java.time.Duration;

/**
 * The only seam between the gateway core and an upstream. The core talks to this interface,
 * so mock providers, real OpenAI-compatible providers (OpenAI, Groq, Ollama, ...) or an
 * in-process fake in tests can be swapped without touching routing, metering or caching.
 */
public interface ProviderAdapter {

    /** Non-streaming call. {@code body} is the caller's request; the adapter sets the model. */
    ObjectNode complete(ModelTarget target, ObjectNode body, Duration timeout) throws ProviderException;

    /** Opens a streaming call; returns once the upstream has answered 200 with headers. */
    UpstreamStream openStream(ModelTarget target, ObjectNode body, Duration timeout) throws ProviderException;
}
