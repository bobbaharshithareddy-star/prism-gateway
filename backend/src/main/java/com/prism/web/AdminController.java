package com.prism.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.prism.gateway.AdminService;
import com.prism.routing.RoutingEval;
import com.prism.store.RequestLog;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Admin plane (requires the admin token, see {@link AdminTokenInterceptor}). */
@RestController
@RequestMapping("/admin")
public class AdminController {

    private final AdminService admin;
    private final ObjectMapper mapper;

    public AdminController(AdminService admin, ObjectMapper mapper) {
        this.admin = admin;
        this.mapper = mapper;
    }

    /** With key: one summary. Without: one summary per key (for the console). */
    @GetMapping("/usage")
    public Object usage(@RequestParam(required = false) String key, @RequestParam(required = false) String from,
                        @RequestParam(required = false) String to) {
        return key == null || key.isBlank() ? admin.usageAll(from, to) : admin.usage(key, from, to);
    }

    @GetMapping("/logs")
    public List<RequestLog> logs(@RequestParam(required = false) String key,
                                 @RequestParam(defaultValue = "50") int limit) {
        return admin.logs(key, limit);
    }

    @GetMapping("/cache/stats")
    public Map<String, Object> cacheStats(@RequestParam(required = false) String key) {
        return admin.cacheStats(key);
    }

    @GetMapping("/cache/entries")
    public List<Map<String, Object>> cacheEntries(@RequestParam(required = false) String key) {
        return admin.cacheEntries(key);
    }

    @DeleteMapping("/cache")
    public Map<String, Object> clearCache(@RequestParam(required = false) String key) {
        return Map.of("removed", admin.clearCache(key));
    }

    @GetMapping("/keys")
    public List<Map<String, Object>> keys() {
        return admin.keys();
    }

    @GetMapping("/models")
    public Map<String, Object> models() {
        return admin.models();
    }

    @GetMapping("/providers/health")
    public List<Map<String, Object>> providerHealth() {
        return admin.providers();
    }

    /** Demo helper: read a mock provider's failure-injection config. */
    @GetMapping("/providers/{name}/fault")
    public JsonNode getFault(@PathVariable String name) throws IOException, InterruptedException {
        return mapper.readTree(admin.providerFaultConfig(name));
    }

    /** Demo helper: e.g. {"mode":"down"}, {"latency_ms":3000}, {"fail_rate":0.3}, {"mode":"ok"}. */
    @PostMapping("/providers/{name}/fault")
    public JsonNode setFault(@PathVariable String name, @RequestBody ObjectNode body)
            throws IOException, InterruptedException {
        return mapper.readTree(admin.injectFault(name, body));
    }

    @GetMapping("/routing/eval")
    public RoutingEval.Report routingEval(@RequestParam(required = false) String file) throws IOException {
        return admin.routingEval(file);
    }

    @PostMapping("/routing/classify")
    public Map<String, Object> classify(@RequestBody Map<String, String> body) {
        return admin.classify(body.getOrDefault("prompt", ""));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, Object>> badRequest(IllegalArgumentException e) {
        return error(HttpStatus.BAD_REQUEST, "invalid_request_error", e.getMessage());
    }

    @ExceptionHandler(IOException.class)
    public ResponseEntity<Map<String, Object>> upstream(IOException e) {
        return error(HttpStatus.BAD_GATEWAY, "upstream_error", "Could not reach provider admin endpoint: "
                + e.getMessage());
    }

    private static ResponseEntity<Map<String, Object>> error(HttpStatus status, String type, String message) {
        return ResponseEntity.status(status).body(Map.of("error", Map.of("message", String.valueOf(message),
                "type", type, "code", type)));
    }
}
