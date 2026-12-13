package com.prism.web;

import com.prism.gateway.ResponseSink;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/** Writes gateway responses straight to the servlet response; SSE is flushed per event. */
final class ServletResponseSink implements ResponseSink {

    private final HttpServletResponse response;

    ServletResponseSink(HttpServletResponse response) {
        this.response = response;
    }

    @Override
    public void sendJson(int status, Map<String, String> headers, byte[] body) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        headers.forEach(response::setHeader);
        response.setContentLength(body.length);
        response.getOutputStream().write(body);
        response.flushBuffer();
    }

    @Override
    public SseWriter startStream(Map<String, String> headers) throws IOException {
        response.setStatus(200);
        response.setContentType("text/event-stream");
        response.setCharacterEncoding("UTF-8");
        response.setHeader("Cache-Control", "no-cache");
        response.setHeader("X-Accel-Buffering", "no"); // tell nginx-style proxies not to buffer
        headers.forEach(response::setHeader);
        response.flushBuffer(); // commit headers before the first token
        ServletOutputStream out = response.getOutputStream();
        return new SseWriter() {
            @Override
            public void write(String text) throws IOException {
                out.write(text.getBytes(StandardCharsets.UTF_8));
            }

            @Override
            public void flush() throws IOException {
                out.flush();
            }
        };
    }
}
