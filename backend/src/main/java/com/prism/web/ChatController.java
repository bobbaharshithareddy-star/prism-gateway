package com.prism.web;

import com.prism.gateway.PrismGateway;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/** OpenAI-compatible data plane. */
@RestController
public class ChatController {

    private final PrismGateway gateway;

    public ChatController(PrismGateway gateway) {
        this.gateway = gateway;
    }

    /** Body is read raw and handed to the gateway, which writes JSON or an SSE stream. */
    @PostMapping("/v1/chat/completions")
    public void chatCompletions(HttpServletRequest request, HttpServletResponse response) throws IOException {
        byte[] body = request.getInputStream().readAllBytes();
        gateway.chat.handle(request.getHeader("Authorization"), body, new ServletResponseSink(response));
    }

    /** OpenAI-style model list: aliases plus concrete models. */
    @GetMapping("/v1/models")
    public Map<String, Object> models() {
        List<Map<String, Object>> data = gateway.catalog.publicModelNames().stream()
                .map(id -> Map.<String, Object>of("id", id, "object", "model", "owned_by", "prism"))
                .toList();
        return Map.of("object", "list", "data", data);
    }

    @GetMapping("/health")
    public Map<String, String> health() {
        return Map.of("status", "ok");
    }
}
