package com.prism.gateway;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.prism.budget.BudgetTracker;
import com.prism.cache.CacheKey;
import com.prism.cache.CachePolicy;
import com.prism.cache.SemanticCache;
import com.prism.metering.CostCalculator;
import com.prism.metering.TokenUsage;
import com.prism.provider.AllProvidersFailedException;
import com.prism.provider.FailoverExecutor;
import com.prism.provider.ProviderAdapter;
import com.prism.provider.ProviderException;
import com.prism.provider.UpstreamStream;
import com.prism.ratelimit.SlidingWindowRateLimiter;
import com.prism.routing.DifficultyClassifier;
import com.prism.routing.ModelCatalog;
import com.prism.routing.ResolvedRoute;
import com.prism.routing.RouteDecision;
import com.prism.store.GatewayStore;
import com.prism.store.RequestLog;
import com.prism.tenant.KeyRegistry;
import com.prism.tenant.VirtualKey;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The data plane: {@code POST /v1/chat/completions}.
 *
 * <p>Admission order (cheapest and most fundamental first):
 * <ol>
 *   <li>authenticate virtual key → 401 authentication_error</li>
 *   <li>validate body → 400 invalid_request_error</li>
 *   <li>model/alias exists → 404 not_found_error</li>
 *   <li>model on the key's allowlist → 403 model_not_allowed</li>
 *   <li>requests-per-minute → 429 rate_limit_exceeded</li>
 *   <li>monthly budget → 402 budget_exceeded</li>
 * </ol>
 * Then: auto-route (if {@code auto}) → semantic cache → upstream with retries/failover →
 * meter from provider-reported usage → log. Every request, including rejections, is logged.
 */
public final class ChatGateway {

    private static final Logger LOG = Logger.getLogger(ChatGateway.class.getName());

    private final KeyRegistry keys;
    private final ModelCatalog catalog;
    private final DifficultyClassifier classifier;
    private final SlidingWindowRateLimiter limiter;
    private final BudgetTracker budget;
    private final CachePolicy cachePolicy;
    private final SemanticCache cache;
    private final ProviderAdapter adapter;
    private final FailoverExecutor failover;
    private final CostCalculator costs;
    private final GatewayStore store;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final Duration upstreamTimeout;
    private final Duration streamIdleTimeout;
    private final long replayDelayMs;
    private static final Object END_OF_STREAM = new Object();

    public ChatGateway(KeyRegistry keys, ModelCatalog catalog, DifficultyClassifier classifier,
                       SlidingWindowRateLimiter limiter, BudgetTracker budget, CachePolicy cachePolicy,
                       SemanticCache cache, ProviderAdapter adapter, FailoverExecutor failover, CostCalculator costs,
                       GatewayStore store, ObjectMapper mapper, Clock clock, Duration upstreamTimeout,
                       Duration streamIdleTimeout, long replayDelayMs) {
        this.keys = keys;
        this.catalog = catalog;
        this.classifier = classifier;
        this.limiter = limiter;
        this.budget = budget;
        this.cachePolicy = cachePolicy;
        this.cache = cache;
        this.adapter = adapter;
        this.failover = failover;
        this.costs = costs;
        this.store = store;
        this.mapper = mapper;
        this.clock = clock;
        this.upstreamTimeout = upstreamTimeout;
        this.streamIdleTimeout = streamIdleTimeout;
        this.replayDelayMs = replayDelayMs;
    }

    /** Mutable per-request trace that becomes the {@link RequestLog} row. */
    private static final class Trace {
        final String requestId = "req_" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
        final Instant createdAt;
        final long startNanos = System.nanoTime();
        String virtualKey;
        String team;
        String requestedModel;
        String resolvedProvider;
        String resolvedModel;
        String status = "internal_error";
        int httpStatus = 500;
        TokenUsage usage = TokenUsage.ZERO;
        BigDecimal cost = BigDecimal.ZERO;
        String cache = "none"; // none (not reached) | off (disabled) | skip (not cacheable) | miss | hit
        boolean fallback;
        String routeReason;
        int retries;
        long upstreamLatencyMs;
        boolean stream;
        String error;
        boolean logged;

        Trace(Instant now) {
            this.createdAt = now;
        }
    }

    public void handle(String authorization, byte[] rawBody, ResponseSink sink) throws IOException {
        Trace t = new Trace(clock.instant());
        try {
            process(authorization, rawBody, sink, t);
        } catch (GatewayException e) {
            t.status = e.logStatus();
            t.httpStatus = e.httpStatus();
            t.error = e.getMessage();
            t.retries = Math.max(t.retries, e.retries());
            finish(t);
            sendError(sink, t, e.httpStatus(), e.type(), e.getMessage(), e.headers());
        } catch (RuntimeException e) {
            LOG.log(Level.SEVERE, "Unhandled error in request " + t.requestId, e);
            t.status = "internal_error";
            t.httpStatus = 500;
            t.error = "internal error";
            finish(t);
            sendError(sink, t, 500, "internal_error", "Internal gateway error (request " + t.requestId + ")", Map.of());
        } finally {
            finish(t);
        }
    }

    private void process(String authorization, byte[] rawBody, ResponseSink sink, Trace t)
            throws GatewayException, IOException {
        // 1. authenticate
        String token = bearer(authorization);
        t.virtualKey = KeyRegistry.mask(token);
        VirtualKey key = keys.authenticate(token).orElseThrow(() -> new GatewayException(401,
                "authentication_error", "rejected_auth",
                "Invalid or missing virtual key. Send 'Authorization: Bearer <virtual-key>'."));
        t.virtualKey = key.virtualKey();
        t.team = key.team();

        // 2. validate
        ObjectNode body = parseBody(rawBody, t);
        String model = body.path("model").asText();

        // 3. model exists
        if (!catalog.isKnown(model)) {
            throw new GatewayException(404, "not_found_error", "rejected_unknown_model",
                    "The model '" + model + "' does not exist. Available models and aliases: "
                            + String.join(", ", catalog.publicModelNames()));
        }
        // 4. allowlist
        if (!key.allows(model)) {
            throw new GatewayException(403, "model_not_allowed", "rejected_allowlist",
                    "Model '" + model + "' is not allowed for this key. Allowed: "
                            + String.join(", ", key.modelAllowlist()));
        }
        // 5. rate limit (atomic check-and-admit)
        long waitMs = limiter.tryAcquire(key.virtualKey(), key.requestsPerMinute());
        if (waitMs > 0) {
            long retryAfter = (waitMs + 999) / 1000;
            throw new GatewayException(429, "rate_limit_exceeded", "rejected_rate_limit",
                    "Rate limit of " + key.requestsPerMinute() + " requests/minute exceeded for this key. Retry in "
                            + retryAfter + "s.", Map.of("Retry-After", String.valueOf(retryAfter)), 0);
        }
        // 6. budget
        if (budget.isExhausted(key)) {
            throw new GatewayException(402, "budget_exceeded", "rejected_budget",
                    "Monthly budget of $" + key.monthlyBudgetUsd().stripTrailingZeros().toPlainString() + " exhausted for this key (spent $"
                            + CostCalculator.format(budget.spent(key.virtualKey())) + " this month).");
        }

        // route
        String target = model;
        if (catalog.isAuto(model)) {
            RouteDecision d = classifier.classify(lastUserText(body));
            target = catalog.tierFor(d.complex());
            t.routeReason = d.reason(target);
        }
        ResolvedRoute route = catalog.resolve(target).orElseThrow(() -> new GatewayException(404,
                "not_found_error", "rejected_unknown_model", "The model '" + model + "' has no routable upstream."));

        // semantic cache
        Optional<CacheKey> cacheKey = Optional.empty();
        if (key.cacheEnabled()) {
            cacheKey = cachePolicy.keyFor(body);
            t.cache = cacheKey.isPresent() ? "miss" : "skip";
        } else {
            t.cache = "off";
        }
        if (cacheKey.isPresent()) {
            Optional<SemanticCache.Match> hit = cache.lookup(key.virtualKey(), route.resolvedName(), cacheKey.get(),
                    key.similarityThreshold());
            if (hit.isPresent()) {
                serveFromCache(key, hit.get(), sink, t);
                return;
            }
        }

        if (t.stream) {
            streamUpstream(key, body, route, cacheKey, sink, t);
        } else {
            completeUpstream(key, body, route, cacheKey, sink, t);
        }
    }

    // ---------------------------------------------------------------- non-streaming

    private void completeUpstream(VirtualKey key, ObjectNode body, ResolvedRoute route, Optional<CacheKey> cacheKey,
                                  ResponseSink sink, Trace t) throws GatewayException, IOException {
        FailoverExecutor.Outcome<ObjectNode> o = callUpstream(route,
                target -> adapter.complete(target, body, upstreamTimeout), t);
        ObjectNode response = o.value();
        TokenUsage usage = TokenUsage.fromJson(response.get("usage"));
        if (usage == null) {
            usage = TokenUsage.ZERO;
            t.error = "provider returned no usage; request metered at 0 tokens";
        }
        BigDecimal cost = costs.cost(o.target().model(), usage);
        t.usage = usage;
        t.cost = cost;
        t.status = "ok";
        t.httpStatus = 200;
        account(key, usage, cost, false);
        finish(t);

        // Store in the cache BEFORE replying: a client that sends a paraphrase the moment it
        // receives this response must already find the entry.
        String content = response.path("choices").path(0).path("message").path("content").asText("");
        String finish = response.path("choices").path(0).path("finish_reason").asText("stop");
        if (cacheKey.isPresent() && !content.isEmpty() && !"length".equals(finish)) {
            cache.put(key.virtualKey(), route.resolvedName(), cacheKey.get(), content, o.target().label(),
                    o.target().model());
        }

        sink.sendJson(200, headers(t, o.target().label(), true), mapper.writeValueAsBytes(response));
    }

    // ---------------------------------------------------------------- streaming

    private void streamUpstream(VirtualKey key, ObjectNode body, ResolvedRoute route, Optional<CacheKey> cacheKey,
                                ResponseSink sink, Trace t) throws GatewayException, IOException {
        // Failover happens before any byte is sent; once streaming starts we never splice providers.
        FailoverExecutor.Outcome<UpstreamStream> o = callUpstream(route,
                target -> adapter.openStream(target, body, upstreamTimeout), t);
        ResponseSink.SseWriter out;
        try {
            out = sink.startStream(headers(t, o.target().label(), false));
        } catch (IOException e) {
            o.value().close();
            t.status = "client_disconnected";
            t.httpStatus = 499;
            throw e;
        }

        StringBuilder content = new StringBuilder();
        TokenUsage usage = null;
        String finishReason = null;
        boolean sawDone = false;
        boolean clientGone = false;
        boolean idleTimedOut = false;

        // Upstream lines are read on a separate virtual thread and handed over through a queue,
        // so an upstream that goes silent mid-stream is detected by poll() timing out (a blocked
        // socket read cannot be interrupted reliably).
        BlockingQueue<Object> lines = new LinkedBlockingQueue<>();
        UpstreamStream up = o.value();
        Thread reader = Thread.ofVirtual().name("prism-upstream-" + t.requestId).start(() -> {
            try {
                String l;
                while ((l = up.readLine()) != null) {
                    lines.add(l);
                }
                lines.add(END_OF_STREAM);
            } catch (IOException e) {
                lines.add(e);
            }
        });
        try {
            while (true) {
                Object item = lines.poll(streamIdleTimeout.toMillis(), TimeUnit.MILLISECONDS);
                if (item == null) {
                    idleTimedOut = true;
                    break;
                }
                if (!(item instanceof String line)) {
                    break; // end of stream or upstream I/O error
                }
                if (line.startsWith("data:") && "[DONE]".equals(line.substring(5).trim())) {
                    sawDone = true; // held back: written after the log and cache entry are saved
                    continue;
                }
                try {
                    out.write(line + "\n");
                    if (line.isEmpty()) {
                        out.flush();
                    }
                } catch (IOException e) {
                    clientGone = true;
                    break;
                }
                if (!line.startsWith("data:")) {
                    continue;
                }
                String data = line.substring(5).trim();
                JsonNode chunk = parseQuietly(data);
                if (chunk == null) {
                    continue;
                }
                TokenUsage u = TokenUsage.fromJson(chunk.get("usage"));
                if (u != null) {
                    usage = u;
                }
                JsonNode choice = chunk.path("choices").path(0);
                content.append(choice.path("delta").path("content").asText(""));
                if (choice.hasNonNull("finish_reason")) {
                    finishReason = choice.get("finish_reason").asText();
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            // Close off-thread: never let a stuck upstream connection delay the client response.
            Thread.ofVirtual().start(up::close);
            reader.interrupt();
        }

        if (usage == null) {
            usage = TokenUsage.ZERO;
        }
        BigDecimal cost = costs.cost(o.target().model(), usage);
        t.usage = usage;
        t.cost = cost;
        if (clientGone) {
            t.status = "client_disconnected";
            t.httpStatus = 499;
            t.error = "client disconnected mid-stream";
        } else if (!sawDone) {
            t.status = "stream_error";
            t.httpStatus = 200;
            t.error = idleTimedOut
                    ? "upstream stream idle for more than " + streamIdleTimeout.toMillis() + "ms"
                    : "upstream stream ended unexpectedly";
            writeStreamError(out, t.error);
        } else {
            t.status = "ok";
            t.httpStatus = 200;
            if (t.usage.total() == 0) {
                t.error = "provider sent no usage in stream; metered at 0 tokens";
            }
        }
        account(key, usage, cost, false);
        finish(t);

        if (sawDone && !clientGone && cacheKey.isPresent() && content.length() > 0 && !"length".equals(finishReason)) {
            cache.put(key.virtualKey(), route.resolvedName(), cacheKey.get(), content.toString(), o.target().label(),
                    o.target().model());
        }
        if (sawDone && !clientGone) {
            try {
                out.write("data: [DONE]\n\n");
                out.flush();
            } catch (IOException e) {
                // client left right at the end; the request is already logged and metered
            }
        }
    }

    private void writeStreamError(ResponseSink.SseWriter out, String message) {
        ObjectNode err = mapper.createObjectNode();
        ObjectNode e = err.putObject("error");
        e.put("message", message);
        e.put("type", "upstream_error");
        e.put("code", "stream_interrupted");
        try {
            out.write("data: " + err + "\n\n");
            out.write("data: [DONE]\n\n");
            out.flush();
        } catch (IOException ignored) {
            // client already gone
        }
    }

    // ---------------------------------------------------------------- cache hits

    private void serveFromCache(VirtualKey key, SemanticCache.Match match, ResponseSink sink, Trace t)
            throws IOException {
        t.cache = "hit";
        t.status = "cache_hit";
        t.httpStatus = 200;
        t.usage = TokenUsage.ZERO;
        t.cost = BigDecimal.ZERO;
        account(key, TokenUsage.ZERO, BigDecimal.ZERO, true);
        finish(t);

        Map<String, String> headers = headers(t, "cache:" + match.entry().providerLabel(), true);
        headers.put(PrismHeaders.CACHE_SIMILARITY, String.format(Locale.ROOT, "%.4f", match.similarity()));
        String id = "chatcmpl-cache-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        long created = clock.instant().getEpochSecond();
        String content = match.entry().content();
        String model = match.entry().model();

        if (!t.stream) {
            ObjectNode resp = mapper.createObjectNode();
            resp.put("id", id);
            resp.put("object", "chat.completion");
            resp.put("created", created);
            resp.put("model", model);
            ObjectNode choice = resp.putArray("choices").addObject();
            choice.put("index", 0);
            choice.putObject("message").put("role", "assistant").put("content", content);
            choice.put("finish_reason", "stop");
            putUsage(resp, TokenUsage.ZERO);
            sink.sendJson(200, headers, mapper.writeValueAsBytes(resp));
            return;
        }
        // Replay as a paced SSE stream so clients see the same shape as a live stream.
        headers.remove(PrismHeaders.COST);
        ResponseSink.SseWriter out = sink.startStream(headers);
        out.write("data: " + chunk(id, created, model, mapper.createObjectNode().put("role", "assistant").put("content", ""), null) + "\n\n");
        out.flush();
        String[] words = content.split(" ");
        for (int i = 0; i < words.length; i++) {
            String piece = words[i] + (i < words.length - 1 ? " " : "");
            out.write("data: " + chunk(id, created, model, mapper.createObjectNode().put("content", piece), null) + "\n\n");
            out.flush();
            pause(replayDelayMs);
        }
        ObjectNode last = chunk(id, created, model, mapper.createObjectNode(), "stop");
        putUsage(last, TokenUsage.ZERO);
        out.write("data: " + last + "\n\n");
        out.write("data: [DONE]\n\n");
        out.flush();
    }

    private ObjectNode chunk(String id, long created, String model, ObjectNode delta, String finishReason) {
        ObjectNode c = mapper.createObjectNode();
        c.put("id", id);
        c.put("object", "chat.completion.chunk");
        c.put("created", created);
        c.put("model", model);
        ObjectNode choice = c.putArray("choices").addObject();
        choice.put("index", 0);
        choice.set("delta", delta);
        if (finishReason == null) {
            choice.putNull("finish_reason");
        } else {
            choice.put("finish_reason", finishReason);
        }
        return c;
    }

    private static void putUsage(ObjectNode node, TokenUsage u) {
        node.putObject("usage").put("prompt_tokens", u.promptTokens()).put("completion_tokens", u.completionTokens())
                .put("total_tokens", u.total());
    }

    // ---------------------------------------------------------------- helpers

    private <T> FailoverExecutor.Outcome<T> callUpstream(ResolvedRoute route, FailoverExecutor.Attempt<T> attempt,
                                                         Trace t) throws GatewayException {
        long start = System.nanoTime();
        try {
            FailoverExecutor.Outcome<T> o = failover.execute(route.chain(), attempt);
            t.resolvedProvider = o.target().provider().name();
            t.resolvedModel = o.target().model();
            t.fallback = o.fallback();
            t.retries = o.retries();
            t.upstreamLatencyMs = o.upstreamLatencyMs();
            if (o.fallback()) {
                t.error = "fallback after: " + String.join("; ", o.failures());
            }
            return o;
        } catch (AllProvidersFailedException e) {
            t.upstreamLatencyMs = (System.nanoTime() - start) / 1_000_000;
            throw new GatewayException(502, "upstream_error", "upstream_error",
                    "All providers failed for '" + route.resolvedName() + "': " + String.join("; ", e.failures()),
                    Map.of(), e.retries());
        } catch (ProviderException e) {
            throw new GatewayException(400, "invalid_request_error", "upstream_rejected",
                    "The upstream provider rejected the request as invalid (" + e.upstreamStatus() + ").");
        }
    }

    private void account(VirtualKey key, TokenUsage usage, BigDecimal cost, boolean cacheHit) {
        budget.record(key.virtualKey(), cost);
        store.addUsage(key.virtualKey(), budget.currentMonth(), usage.promptTokens(), usage.completionTokens(), cost,
                cacheHit);
    }

    private Map<String, String> headers(Trace t, String providerLabel, boolean withCost) {
        Map<String, String> h = new LinkedHashMap<>();
        h.put(PrismHeaders.PROVIDER, providerLabel);
        h.put(PrismHeaders.CACHE, "hit".equals(t.cache) ? "hit" : "miss");
        h.put(PrismHeaders.FALLBACK, String.valueOf(t.fallback));
        if (withCost) {
            h.put(PrismHeaders.COST, CostCalculator.format(t.cost));
        }
        h.put(PrismHeaders.REQUEST_ID, t.requestId);
        h.put(PrismHeaders.RETRIES, String.valueOf(t.retries));
        if (t.routeReason != null) {
            h.put(PrismHeaders.ROUTE, t.routeReason.substring(0, t.routeReason.indexOf(' ')));
        }
        return h;
    }

    private void sendError(ResponseSink sink, Trace t, int status, String type, String message,
                           Map<String, String> extra) throws IOException {
        ObjectNode root = mapper.createObjectNode();
        ObjectNode err = root.putObject("error");
        err.put("message", message);
        err.put("type", type);
        err.put("code", type);
        err.put("request_id", t.requestId);
        Map<String, String> h = new LinkedHashMap<>();
        h.put(PrismHeaders.PROVIDER, "none");
        h.put(PrismHeaders.CACHE, "miss");
        h.put(PrismHeaders.FALLBACK, String.valueOf(t.fallback));
        h.put(PrismHeaders.COST, "0");
        h.put(PrismHeaders.REQUEST_ID, t.requestId);
        h.putAll(extra);
        sink.sendJson(status, h, mapper.writeValueAsBytes(root));
    }

    private void finish(Trace t) {
        if (t.logged) {
            return;
        }
        t.logged = true;
        long latency = (System.nanoTime() - t.startNanos) / 1_000_000;
        try {
            store.insertLog(new RequestLog(t.requestId, t.virtualKey, t.team, t.requestedModel, t.resolvedProvider,
                    t.resolvedModel, t.status, t.httpStatus, t.usage.promptTokens(), t.usage.completionTokens(),
                    t.cost, t.cache, t.fallback, t.routeReason, t.retries, latency, t.upstreamLatencyMs, t.stream,
                    t.error, t.createdAt));
        } catch (RuntimeException e) {
            LOG.log(Level.SEVERE, "Failed to write request log " + t.requestId, e);
        }
    }

    private ObjectNode parseBody(byte[] raw, Trace t) throws GatewayException {
        JsonNode node;
        try {
            node = mapper.readTree(raw == null ? new byte[0] : raw);
        } catch (IOException e) {
            throw invalid("Request body is not valid JSON.");
        }
        if (!(node instanceof ObjectNode body)) {
            throw invalid("Request body must be a JSON object.");
        }
        JsonNode model = body.get("model");
        if (model == null || !model.isTextual() || model.asText().isBlank()) {
            throw invalid("'model' is required and must be a string.");
        }
        t.requestedModel = model.asText();
        t.stream = body.path("stream").asBoolean(false);
        JsonNode messages = body.get("messages");
        if (messages == null || !messages.isArray() || messages.isEmpty()) {
            throw invalid("'messages' must be a non-empty array.");
        }
        for (JsonNode m : messages) {
            if (!m.isObject() || !m.path("role").isTextual()) {
                throw invalid("Each message must be an object with a string 'role'.");
            }
        }
        return body;
    }

    private static GatewayException invalid(String message) {
        return new GatewayException(400, "invalid_request_error", "rejected_invalid", message);
    }

    /** Text of the last user message (text parts joined for multi-part content). */
    static String lastUserText(ObjectNode body) {
        ArrayNode messages = (ArrayNode) body.get("messages");
        for (int i = messages.size() - 1; i >= 0; i--) {
            JsonNode m = messages.get(i);
            if (!"user".equals(m.path("role").asText())) {
                continue;
            }
            JsonNode c = m.path("content");
            if (c.isTextual()) {
                return c.asText();
            }
            StringBuilder sb = new StringBuilder();
            c.forEach(part -> sb.append(part.path("text").asText("")).append(' '));
            return sb.toString().trim();
        }
        return "";
    }

    private JsonNode parseQuietly(String data) {
        try {
            return mapper.readTree(data.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            return null;
        }
    }

    private static String bearer(String authorization) {
        if (authorization == null) {
            return null;
        }
        String a = authorization.trim();
        return a.regionMatches(true, 0, "Bearer ", 0, 7) ? a.substring(7).trim() : null;
    }

    private static void pause(long ms) {
        if (ms <= 0) {
            return;
        }
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
