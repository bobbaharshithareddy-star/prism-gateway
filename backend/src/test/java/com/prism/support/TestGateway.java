package com.prism.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.prism.config.DataLoader;
import com.prism.gateway.PrismGateway;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;

/** Builds a full gateway over the real data files, a fake provider and an in-memory store. */
public final class TestGateway {

    public final InMemoryGatewayStore store = new InMemoryGatewayStore();
    public final FakeProviderAdapter provider = new FakeProviderAdapter();
    public final PrismGateway gateway;
    private final ObjectMapper mapper = new ObjectMapper();

    public TestGateway() throws IOException {
        Path data = DataLoader.resolveDataDir("../data");
        gateway = new PrismGateway(new PrismGateway.Settings(data, 2000L, Duration.ofSeconds(5), Duration.ofHours(1),
                100, 0, Map.of()), store, mapper, Clock.systemUTC(), provider);
    }

    public static Path dataDir() {
        return DataLoader.resolveDataDir("../data");
    }

    public CapturingSink send(String key, String model, String prompt) throws IOException {
        return send(key, model, prompt, false);
    }

    public CapturingSink send(String key, String model, String prompt, boolean stream) throws IOException {
        String body = mapper.createObjectNode().put("model", model).put("stream", stream)
                .set("messages", mapper.createArrayNode().add(mapper.createObjectNode().put("role", "user")
                        .put("content", prompt))).toString();
        return sendRaw(key == null ? null : "Bearer " + key, body);
    }

    public CapturingSink sendRaw(String authorization, String body) throws IOException {
        CapturingSink sink = new CapturingSink();
        gateway.chat.handle(authorization, body.getBytes(StandardCharsets.UTF_8), sink);
        return sink;
    }
}
