package com.prism.provider;

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.IOException;

/** An open upstream SSE stream (response headers received, status 200). */
public interface UpstreamStream extends AutoCloseable {

    /** Reads the next raw line ("data: {...}", "" ...); null at end of stream. */
    String readLine() throws IOException;

    @Override
    void close();

    /**
     * Wraps an upstream body. {@code close()} closes the raw stream rather than the reader:
     * BufferedReader.close() would wait for the reader lock held by a blocked readLine().
     */
    static UpstreamStream of(BufferedReader reader, Closeable raw) {
        return new UpstreamStream() {
            @Override
            public String readLine() throws IOException {
                return reader.readLine();
            }

            @Override
            public void close() {
                try {
                    raw.close();
                } catch (IOException ignored) {
                    // closing a dead upstream connection is best-effort
                }
            }
        };
    }
}
