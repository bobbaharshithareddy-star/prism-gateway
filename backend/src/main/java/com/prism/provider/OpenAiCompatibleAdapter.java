package com.prism.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.prism.routing.ModelTarget;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * Adapter for any OpenAI-compatible {@code /chat/completions} endpoint.
 *
 * <p>Every call has a hard timeout: connect timeout plus a per-request timeout that covers
 * the wait for response headers, so a silent provider cannot hang the gateway.
 */
public final class OpenAiCompatibleAdapter implements ProviderAdapter {

    private final HttpClient http;
    private final ObjectMapper mapper;

    public OpenAiCompatibleAdapter(ObjectMapper mapper, Duration connectTimeout) {
        this.mapper = mapper;
        this.http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(connectTimeout)
                .build();
    }

    @Override
    public ObjectNode complete(ModelTarget target, ObjectNode body, Duration timeout) throws ProviderException {
        ObjectNode upstreamBody = prepare(body, target, false);
        HttpResponse<byte[]> resp = send(target, upstreamBody, timeout, HttpResponse.BodyHandlers.ofByteArray());
        if (resp.statusCode() != 200) {
            throw ProviderException.fromStatus(resp.statusCode());
        }
        try {
            JsonNode json = mapper.readTree(resp.body());
            if (!(json instanceof ObjectNode obj) || !json.has("choices")) {
                throw new ProviderException(ProviderException.Kind.RETRYABLE, 200, "malformed response body");
            }
            return obj;
        } catch (IOException e) {
            throw new ProviderException(ProviderException.Kind.RETRYABLE, 200, "unparseable response body");
        }
    }

    @Override
    public UpstreamStream openStream(ModelTarget target, ObjectNode body, Duration timeout) throws ProviderException {
        ObjectNode upstreamBody = prepare(body, target, true);
        HttpResponse<InputStream> resp = send(target, upstreamBody, timeout, HttpResponse.BodyHandlers.ofInputStream());
        if (resp.statusCode() != 200) {
            try (InputStream in = resp.body()) {
                in.readAllBytes();
            } catch (IOException ignored) {
                // draining the error body is best-effort
            }
            throw ProviderException.fromStatus(resp.statusCode());
        }
        InputStream raw = resp.body();
        BufferedReader reader = new BufferedReader(new InputStreamReader(raw, StandardCharsets.UTF_8));
        return UpstreamStream.of(reader, raw);
    }

    private ObjectNode prepare(ObjectNode body, ModelTarget target, boolean stream) {
        ObjectNode copy = body.deepCopy();
        copy.put("model", target.model());
        if (stream) {
            copy.put("stream", true);
            // Ask real OpenAI-style providers to include usage in the final chunk.
            copy.putObject("stream_options").put("include_usage", true);
        } else {
            copy.remove("stream");
            copy.remove("stream_options");
        }
        return copy;
    }

    private <T> HttpResponse<T> send(ModelTarget target, ObjectNode body, Duration timeout,
                                     HttpResponse.BodyHandler<T> handler) throws ProviderException {
        String base = target.provider().baseUrl().replaceAll("/+$", "");
        HttpRequest request;
        try {
            request = HttpRequest.newBuilder(URI.create(base + "/chat/completions"))
                    .timeout(timeout)
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + target.provider().apiKey())
                    .POST(HttpRequest.BodyPublishers.ofByteArray(mapper.writeValueAsBytes(body)))
                    .build();
        } catch (IOException | IllegalArgumentException e) {
            throw new ProviderException(ProviderException.Kind.FAILOVER, 0, "invalid provider configuration");
        }
        try {
            return http.send(request, handler);
        } catch (HttpConnectTimeoutException e) {
            throw new ProviderException(ProviderException.Kind.FAILOVER, 0, "connect timeout");
        } catch (HttpTimeoutException e) {
            throw new ProviderException(ProviderException.Kind.FAILOVER, 0,
                    "timeout after " + timeout.toMillis() + "ms");
        } catch (ConnectException e) {
            throw new ProviderException(ProviderException.Kind.FAILOVER, 0, "connection refused");
        } catch (IOException e) {
            throw new ProviderException(ProviderException.Kind.RETRYABLE, 0, "I/O error");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ProviderException(ProviderException.Kind.FAILOVER, 0, "interrupted");
        }
    }
}
