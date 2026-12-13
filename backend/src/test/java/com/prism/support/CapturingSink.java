package com.prism.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prism.gateway.ResponseSink;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/** Records what the gateway wrote, for assertions. */
public class CapturingSink implements ResponseSink {

    public int status;
    public final Map<String, String> headers = new LinkedHashMap<>();
    public byte[] body = new byte[0];
    public final StringBuilder stream = new StringBuilder();
    public boolean streamed;

    @Override
    public void sendJson(int status, Map<String, String> headers, byte[] body) {
        this.status = status;
        this.headers.putAll(headers);
        this.body = body;
    }

    @Override
    public SseWriter startStream(Map<String, String> headers) {
        this.status = 200;
        this.streamed = true;
        this.headers.putAll(headers);
        return new SseWriter() {
            @Override
            public void write(String text) {
                stream.append(text);
            }

            @Override
            public void flush() {
            }
        };
    }

    public JsonNode json() throws IOException {
        return new ObjectMapper().readTree(new String(body, StandardCharsets.UTF_8));
    }

    public String header(String name) {
        return headers.get(name);
    }
}
