package com.prism.gateway;

import java.io.IOException;
import java.util.Map;

/** Transport-neutral response writer, so the gateway core does not depend on a web framework. */
public interface ResponseSink {

    void sendJson(int status, Map<String, String> headers, byte[] body) throws IOException;

    /** Commits status 200, text/event-stream and the given headers to the client immediately. */
    SseWriter startStream(Map<String, String> headers) throws IOException;

    interface SseWriter {
        void write(String text) throws IOException;

        void flush() throws IOException;
    }
}
