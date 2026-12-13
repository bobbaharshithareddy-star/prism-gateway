package com.prism.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.prism.provider.ProviderAdapter;
import com.prism.provider.ProviderException;
import com.prism.provider.UpstreamStream;
import com.prism.routing.ModelTarget;
import java.io.BufferedReader;
import java.io.StringReader;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * In-process provider. Every answer uses 10 prompt and 20 completion tokens, so expected
 * costs are easy to compute. Failures can be injected per provider name.
 */
public final class FakeProviderAdapter implements ProviderAdapter {

    public static final int PROMPT_TOKENS = 10;
    public static final int COMPLETION_TOKENS = 20;

    private final ObjectMapper mapper = new ObjectMapper();
    private final Map<String, Integer> failWithStatus = new ConcurrentHashMap<>();
    public final AtomicInteger calls = new AtomicInteger();

    public void failProvider(String provider, int status) {
        failWithStatus.put(provider, status);
    }

    public void heal(String provider) {
        failWithStatus.remove(provider);
    }

    @Override
    public ObjectNode complete(ModelTarget target, ObjectNode body, Duration timeout) throws ProviderException {
        calls.incrementAndGet();
        maybeFail(target);
        ObjectNode r = mapper.createObjectNode();
        r.put("id", "chatcmpl-fake");
        r.put("object", "chat.completion");
        r.put("model", target.model());
        ObjectNode choice = r.putArray("choices").addObject();
        choice.put("index", 0);
        choice.putObject("message").put("role", "assistant").put("content", "answer from " + target.label());
        choice.put("finish_reason", "stop");
        r.putObject("usage").put("prompt_tokens", PROMPT_TOKENS).put("completion_tokens", COMPLETION_TOKENS)
                .put("total_tokens", PROMPT_TOKENS + COMPLETION_TOKENS);
        return r;
    }

    @Override
    public UpstreamStream openStream(ModelTarget target, ObjectNode body, Duration timeout) throws ProviderException {
        calls.incrementAndGet();
        maybeFail(target);
        StringBuilder sb = new StringBuilder();
        for (String word : new String[] {"answer ", "from ", target.label()}) {
            sb.append("data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"").append(word)
                    .append("\"},\"finish_reason\":null}]}\n\n");
        }
        sb.append("data: {\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":")
                .append(PROMPT_TOKENS).append(",\"completion_tokens\":").append(COMPLETION_TOKENS).append("}}\n\n");
        sb.append("data: [DONE]\n\n");
        StringReader raw = new StringReader(sb.toString());
        return UpstreamStream.of(new BufferedReader(raw), raw::close);
    }

    private void maybeFail(ModelTarget target) throws ProviderException {
        Integer status = failWithStatus.get(target.provider().name());
        if (status != null) {
            throw ProviderException.fromStatus(status);
        }
    }
}
