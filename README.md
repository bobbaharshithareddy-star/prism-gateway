# Prism — LLM Gateway \& Semantic Cache

Prism is an OpenAI-compatible LLM gateway written in **Java 21 / Spring Boot 3**, with a **React** ops console.
It sits between applications and model providers and, on every request, makes two AI decisions in the hot path:

1. **How hard is this prompt?** The `auto` alias classifies difficulty and sends easy prompts to the cheap tier and hard ones to the strong tier.
2. **Have we answered this before?** A per-tenant **semantic cache** matches on meaning, not exact strings.

Around those it provides streaming pass-through, virtual keys, rate limits, monthly budgets, retries with failover, cost metering per token, a complete request log and a usage API.

|||
|-|-|
|Data plane|`POST /v1/chat/completions` (OpenAI-compatible, streaming and non-streaming)|
|Header contract|`x-prism-provider`, `x-prism-cache`, `x-prism-fallback`, `x-prism-cost-usd` on every response|
|Providers|2 mock providers (`alpha`, `beta`) behind a provider adapter; any OpenAI-compatible API can be added by config|
|Storage|PostgreSQL (Docker) or H2 file database (local, zero install); same SQL|
|Console|React + Vite: usage by key, recent requests, cache hit rate, smart-routing eval, failover drill|

**Demo video:** *https://youtu.be/ALN52QJ6gKA*

|Overview|Failover drill|
|-|-|
|!\[Overview](docs/screenshots/overview.png)|!\[Providers](docs/screenshots/providers.png)|
|**Playground (header contract)**|**Smart-routing eval**|
|!\[Playground](docs/screenshots/playground.png)|!\[Routing](docs/screenshots/routing.png)|

> Built for the Airtribe \\\*AI-first Software Engineering\\\* capstone. The starter pack (problem statement, data files, mock provider and test scripts) comes from <https://github.com/airtribe-projects/prism-capstone> and is included unchanged under `data/`, `scripts/` and `docs/assignment/`.

\---

## Contents

1. [Quick start (Docker)](#1-quick-start-docker)
2. [Run locally in IntelliJ](#2-run-locally-in-intellij-idea)
3. [Seed keys and demo data](#3-seed-keys-and-demo-data)
4. [API reference](#4-api-reference)
5. [Architecture](#5-architecture)
6. [Design decisions](#6-design-decisions): routing, failover, cache scoping, budgets, rate limits, streaming
7. [Verification](#7-verification): smoke test, load test, routing eval, unit tests
8. [Configuration](#8-configuration)
9. [Known limitations](#9-known-limitations)
10. [Project layout](#10-project-layout)

\---

## 1\. Quick start (Docker)

Requirements: Docker Desktop (or Docker Engine with Compose v2).

```bash
git clone https://github.com/bobbaharshithareddy-star/prism-gateway
cd prism-gateway
docker compose up --build
```

|Service|URL|
|-|-|
|Ops console|http://localhost:3000|
|Gateway|http://localhost:8080|
|Mock provider `alpha`|http://localhost:9001|
|Mock provider `beta`|http://localhost:9002|
|PostgreSQL|internal only (volume `prism-pg`)|

The first build downloads Maven and npm dependencies and runs the unit tests (a few minutes). For a faster rebuild: `SKIP\\\_TESTS=true docker compose up --build`.

Try it:

```bash
curl -s http://localhost:8080/v1/chat/completions \\\\
  -H "Authorization: Bearer prism-sk-search-1a2b3c" -H "Content-Type: application/json" \\\\
  -d '{"model":"fast","messages":\\\[{"role":"user","content":"What is a message queue?"}]}' -i
```

Run the provided verification scripts against the stack (Python 3.9+, no dependencies):

```bash
python3 scripts/smoke\\\_test.py --url http://localhost:8080 --key prism-sk-search-1a2b3c --model fast
python3 scripts/load\\\_test.py  --url http://localhost:8080 --key prism-sk-free-7g8h9i --model fast \\\\
        --requests 30 --concurrency 10 --rpm-limit 10
python3 scripts/routing\\\_eval.py
./scripts/demo.sh            # guided walkthrough of the whole demo flow
```

Reset all data (keys are re-seeded, budgets and logs cleared): `docker compose down -v`.

\---

## 2\. Run locally in IntelliJ IDEA

Requirements: **JDK 21**, **Maven 3.9+** (IntelliJ's bundled Maven is fine), **Node 18+**, **Python 3.9+**. No database install is needed: locally the gateway uses an H2 file database in `backend/prism-data/`.

1. **Open the project.** *File → Open…* and pick the repository root. IntelliJ detects `backend/pom.xml`; if it doesn't, right-click `backend/pom.xml` → *Add as Maven Project*.
2. **Set the SDK.** *File → Project Structure → Project → SDK* = 21 (download one from that dialog if needed).
3. **Start the two mock providers** (two IntelliJ terminals, from the repository root):

```bash
   python3 scripts/mock\\\_provider.py --port 9001 --name alpha
   python3 scripts/mock\\\_provider.py --port 9002 --name beta
   ```

4. **Run the gateway.** Open `backend/src/main/java/com/prism/PrismApplication.java` and click ▶ next to `main`.
Make sure the run configuration's *Working directory* is the `backend` folder (IntelliJ's default for a Maven module). The gateway reads `../data`. You can also set `PRISM\\\_DATA\\\_DIR` to an absolute path.
Command-line alternative: `cd backend \\\&\\\& mvn spring-boot:run`.
5. **Run the console** (third terminal):

```bash
   cd frontend
   npm install
   npm run dev        # http://localhost:5173, proxies /v1 and /admin to :8080
   ```

6. **Run the tests**: right-click `backend/src/test/java` → *Run 'All Tests'*, or `cd backend \\\&\\\& mvn test`.
7. **Routing eval without a running gateway**: `cd backend \\\&\\\& mvn -q compile exec:java`.

Reset local data: stop the gateway and delete `backend/prism-data/`.

\---

## 3\. Seed keys and demo data

Loaded from `data/` at startup: `model\\\_pricing.json`, `seed\\\_keys.json` and `gateway\\\_config.json` (derived from `gateway\\\_config.sample.json` with the same provider, model and alias names, plus an explicit model list per provider). Seed keys are inserted into the database if absent; the database is then the source of truth.

|Key|Team|Allowlist|RPM|Monthly budget|Semantic cache|
|-|-|-|-|-|-|
|`prism-sk-search-1a2b3c`|search|fast|60|$50|on, threshold 0.92|
|`prism-sk-research-4d5e6f`|research|fast, smart, auto|300|$500|off|
|`prism-sk-free-7g8h9i`|free-tier|fast|10|$5|on, threshold 0.85|
|`prism-sk-budget-demo-0j1k2l`|budget-demo|fast|60|$0.00001|off|

Aliases: `fast` → `alpha-small`, falling back to `beta-small`; `smart` → `alpha-large`, falling back to `beta-large`; `auto` → `fast` or `smart` by difficulty.
Admin token (demo): `prism-admin-demo`, sent as `X-Admin-Token`.

\---

## 4\. API reference

### Data plane

`POST /v1/chat/completions`, authenticated with `Authorization: Bearer <virtual-key>`. The request and response bodies are OpenAI's. Any extra fields (temperature, max\_tokens, tools…) are forwarded upstream.

```json
{ "model": "fast", "stream": false,
  "messages": \\\[{ "role": "user", "content": "What is a message queue?" }] }
```

Response headers:

|Header|Meaning|
|-|-|
|`x-prism-provider`|upstream that served it, e.g. `alpha/alpha-small`; `cache:alpha/alpha-small` on a cache hit; `none` on a rejection|
|`x-prism-cache`|`hit` or `miss`|
|`x-prism-fallback`|`true` only if a fallback model served it|
|`x-prism-cost-usd`|cost of this request, e.g. `0.0000135` (`0` for cache hits and rejections; not sent on streams, see below)|
|`x-prism-route`|`auto` only: chosen tier (`fast`/`smart`)|
|`x-prism-retries`|retries spent on transient errors|
|`x-prism-request-id`|id of the request-log row|
|`x-prism-cache-similarity`|cache hits only: cosine similarity of the match|

Streaming (`"stream": true`): `text/event-stream`. Upstream chunks are forwarded line by line and flushed as they arrive, ending with `data: \\\[DONE]`. The provider/cache/fallback headers are sent before the first byte. The cost is not known until the end, so it is recorded in the request log and usage API rather than in a header.

Errors always have the OpenAI shape `{"error": {"message", "type", "code", "request\\\_id"}}`:

|Check (in this order)|Status|`type`|Log status|
|-|-|-|-|
|Missing or unknown virtual key|401|`authentication\\\_error`|`rejected\\\_auth`|
|Malformed body (no model, empty messages, bad JSON)|400|`invalid\\\_request\\\_error`|`rejected\\\_invalid`|
|Unknown model or alias|404|`not\\\_found\\\_error`|`rejected\\\_unknown\\\_model`|
|Model not on the key's allowlist|403|`model\\\_not\\\_allowed`|`rejected\\\_allowlist`|
|Requests-per-minute exceeded (+ `Retry-After`)|429|`rate\\\_limit\\\_exceeded`|`rejected\\\_rate\\\_limit`|
|Monthly budget exhausted|402|`budget\\\_exceeded`|`rejected\\\_budget`|
|Every provider in the chain failed|502|`upstream\\\_error`|`upstream\\\_error`|
|Provider rejected the request as invalid|400|`invalid\\\_request\\\_error`|`upstream\\\_rejected`|

`GET /v1/models` lists aliases and models. `GET /health` is a liveness check.

### Admin plane (header `X-Admin-Token: prism-admin-demo`)

|Endpoint|Purpose|
|-|-|
|`GET /admin/usage?key=\\\&from=\\\&to=`|Totals for a key over a window (`from`/`to` as `YYYY-MM-DD`, with `to` inclusive, or ISO instants; default: this month). Without `key`: one summary per key.|
|`GET /admin/logs?key=\\\&limit=`|Recent request-log entries, newest first|
|`GET /admin/cache/stats?key=`|Hits, misses and hit rate, overall and per key|
|`GET /admin/cache/entries?key=` · `DELETE /admin/cache?key=`|Inspect or clear cache entries|
|`GET /admin/keys`|Tenants with month-to-date spend, budget state and current rate-limit window|
|`GET /admin/models`|Aliases, price table, retry policy|
|`GET /admin/providers/health`|Per-provider error rate, avg/p95 latency and healthy flag over the last 60 s|
|`GET/POST /admin/providers/{name}/fault`|Demo helper: read or set a mock provider's failure injection|
|`GET /admin/routing/eval?file=`|Runs the routing eval (`routing\\\_eval.jsonl` or `routing\\\_eval\\\_holdout.jsonl`)|
|`POST /admin/routing/classify` `{"prompt": "…"}`|Classifies one prompt (no upstream call)|

Example usage response (snake\_case, as in the API contract):

```json
{ "key": "prism-sk-free-7g8h9i", "team": "free-tier", "from": "2026-12-10T18:12:56.879Z", "to": "...",
  "requests": 10, "prompt\\\_tokens": 120, "completion\\\_tokens": 259, "cost\\\_usd": 0.0001734,
  "cache\\\_hits": 0, "rejected": 20, "errors": 0 }
```

\---

## 5\. Architecture

```mermaid
flowchart LR
    C\\\[Client / OpenAI SDK] -->|Bearer virtual key| API\\\[ChatController<br/>/v1/chat/completions]
    UI\\\[React console] -->|X-Admin-Token| ADM\\\[AdminController<br/>/admin/\\\*]
    API --> GW\\\[ChatGateway]
    GW --> K\\\[KeyRegistry<br/>auth + allowlist]
    GW --> RL\\\[SlidingWindowRateLimiter]
    GW --> B\\\[BudgetTracker]
    GW --> DC\\\[DifficultyClassifier<br/>auto routing]
    GW --> SC\\\[SemanticCache<br/>per key + alias]
    GW --> FO\\\[FailoverExecutor<br/>retry, backoff, fallback]
    FO --> AD\\\[ProviderAdapter]
    AD -->|HTTP + timeout| A\\\[(alpha mock)]
    AD -->|HTTP + timeout| BB\\\[(beta mock)]
    FO --> H\\\[ProviderHealthTracker]
    GW --> M\\\[CostCalculator]
    GW --> ST\\\[(GatewayStore<br/>PostgreSQL / H2)]
    ADM --> ST
```

**Request lifecycle:** authenticate → validate → model exists → allowlist → rate limit → budget → (`auto`: classify) → resolve the alias to a chain → cache lookup → upstream through the failover executor → meter from provider-reported usage → account → log → respond (or stream).

**Framework-free core.** Everything under `config`, `tenant`, `ratelimit`, `budget`, `routing`, `provider`, `cache`, `metering`, `store` and `gateway` is plain Java (plus Jackson). Spring Boot lives only in `web/`: controllers, wiring and admin auth. The core is unit-tested without Spring, and providers or storage can be swapped without touching it.

**Provider adapter.** `ProviderAdapter` is the only seam to upstreams. `OpenAiCompatibleAdapter` talks to any `/chat/completions` endpoint with a connect timeout and a per-request timeout. Tests use an in-process `FakeProviderAdapter`. To add a real provider, append it to `providers` in `data/gateway\\\_config.json`, add its models to `model\\\_pricing.json`, and pass its key with `PRISM\\\_PROVIDER\\\_<NAME>\\\_API\\\_KEY`.

\---

## 6\. Design decisions

### Smart routing (`auto`)

A weighted, engineered-signal classifier (`routing/DifficultyClassifier.java`) scores the **task being asked**, not the prompt's length:

* **Signals that the task is hard (+):** proof requests (+4); design or planning tasks (+3); estimation, "show your reasoning", *why* questions, comparison or trade-off judgements, causal diagnosis, algorithm or code generation, complexity bounds (+2 each); explanation requested, ranked or verified answers, guarantees/anomalies, rollback handling (+1); hard domain vocabulary such as consistency, quorum, p99 or proration (+1 each, capped at +3).
* **Signals that the task is a lookup (−):** transform tasks (translate, convert, extract, rewrite, format) −3; lookups and definitions ("who is", "what does X mean", "what is the timestamp") −2; simple arithmetic checks −2; the answer is in pasted context ("here is…", "below is…") −1; a short output is requested −1.
* Score ≥ 3 → `smart`, otherwise `fast`. The decision and the signals that fired are written to the request log's `route\\\_reason`, e.g. `smart (score 4 >= 3): proof request(+4)`.
* Prompts are truncated to 4,000 characters before classification. The classifier is offline and deterministic and runs in microseconds.
* The labels in `routing\\\_eval.jsonl` are used only for scoring, never by the router. `scripts/routing\\\_eval.py` keeps them client-side and asks the gateway only to classify.

**Results:** 20/20 (100%) on the provided set, where a length-only baseline gets 55%, and 12/12 on a hold-out set I wrote (`data/routing\\\_eval\\\_holdout.jsonl`). Caveat: I wrote the signals with the provided set visible, so treat 100% as optimistic. The hold-out set is small, and I wrote it too. Likely failure modes are covered in [Known limitations](#9-known-limitations).

### Retries and failover

* An alias resolves to an ordered chain: primary model, then fallbacks (`fast`: alpha-small → beta-small).
* **Transient errors** (500/502/504, I/O reset): retried on the same model with exponential backoff (200 ms, then 400 ms; 3 attempts).
* **Provider down or unusable** (503, 429, timeout, connection refused, rejected credentials, model missing): fail over to the next model immediately, with no backoff.
* **Client errors** (other 4xx): returned as 400. No retry or failover, since every provider would reject the same request.
* **Timeouts:** connect ≤ 2 s; the wait for response headers is limited by `upstream\\\_timeout\\\_ms` (2000 ms). A provider slowed to 3 s is abandoned at 2 s and beta serves the request (measured ≈ 2.0 s end to end). Streams also have an **idle timeout** (15 s without a line): the client gets an error event and `\\\[DONE]`. That wait runs on a separate virtual thread, so a silent upstream can never hang the request.
* **Degradation:** `ProviderHealthTracker` keeps a 60 s window per provider. A provider with ≥ 5 samples and an error rate ≥ 50% (or p95 latency over 5 s) is *degraded* and gets only one attempt with no retries, so an outage costs one fast failure. The primary is **always tried first**, so traffic returns as soon as it recovers.
* **Mid-stream failure:** failover only happens before the first byte. Once tokens have been sent, Prism never splices another provider's output. It ends the stream with `data: {"error":{…,"code":"stream\\\_interrupted"}}` and `data: \\\[DONE]`, and logs `stream\\\_error`.
* `x-prism-fallback: true` plus `fallback=true` in the log, with the failure chain in the log's `error` field (e.g. `fallback after: alpha/alpha-small: unavailable (503)`).

### Semantic cache and scoping

* **Scope:** entries live in buckets keyed by **(virtual key, resolved alias/model)**. A lookup only scans its own bucket, so another tenant's answer can never be returned, even at threshold 0 (covered by a unit test). For `auto`, the scope is the tier it resolved to.
* **What is matched:** the **last user message** is matched semantically. Everything else that shapes the answer (system prompt, earlier turns, temperature, max\_tokens, tools…) must match **exactly** (SHA-256 context hash). A paraphrased follow-up therefore only hits within the same conversation; this is my answer to the `req\\\_multiturn` question.
* **Embedding:** an offline, deterministic **bag-of-concepts** embedder (`cache/LexicalEmbedder.java`). It lower-cases; rewrites phrases to concepts ("money back" → refund, "2FA"/"two-factor" → twofactor, "log in" → login); drops function words but keeps negations (not, no, never); applies light stemming and a small synonym table (bought → purchase, yearly → annual); and down-weights generic framing words (steps, policy, way… weight 0.3). Similarity is cosine; the threshold is per key (0.92 search, 0.85 free-tier).
* **Observed similarities:**

|Pair|Cosine|Result|
|-|-|-|
|`req\\\_cache\\\_a1` vs `a2` (password reset paraphrase)|1.000|hit|
|`req\\\_cache\\\_b1` vs `b2` (refund paraphrase)|0.971|hit|
|`req\\\_cache\\\_a1` vs `a3` (password vs 2FA reset)|0.667|miss|
|"Is 91 divisible by 7?" vs "Is 92 divisible by 7?"|0.667|miss|
|"Is caching safe here?" vs "Is caching not safe here?"|0.816|miss|
|unrelated (load balancer vs TCP/UDP)|0.000|miss|

* **Not cached:** responses that are not successful, are empty or were cut off (`finish\\\_reason: length`); time-sensitive prompts (current, today, latest, right now…, as with `req\\\_no\\\_cache`); non-text content; prompts with no content words; keys with the cache disabled.
* **Streaming and the cache:** a streaming miss is cached once the stream completes normally. A streaming hit is **replayed as a paced SSE stream** (role chunk, word chunks, final chunk, `\\\[DONE]`) with `x-prism-cache: hit`.
* **Hits cost $0** and return `usage` of 0 tokens. That is what the tenant is billed, and it keeps client-side token sums reconciled with the usage API.
* **Eviction:** TTL of 24 h (`PRISM\\\_CACHE\\\_TTL\\\_HOURS`), plus a cap of 500 entries per (key, alias) bucket with oldest evicted first. Entries are persisted and reloaded at startup. Expired rows are deleted on load and on lookup.
* **Swappable:** `Embedder` is an interface. A neural model (an embeddings API, or a local ONNX MiniLM) would generalize to paraphrases with no shared vocabulary, which the lexical embedder cannot.

### Metering and budgets

* Cost = `(prompt\\\_tokens × input\\\_per\\\_1m + completion\\\_tokens × output\\\_per\\\_1m) / 1e6`, using the **provider-reported** `usage` and the price table, as `BigDecimal` at 10 decimal places. The same value goes to the header, the log row and the usage totals, so they reconcile exactly. Client-declared token counts are never used.
* Budgets are per **calendar month (UTC)**. Month-to-date spend is held in memory (an O(1) read, updated atomically with `ConcurrentHashMap.merge`). It is persisted to `usage\\\_monthly` with atomic `SET x = x + ?` updates and re-seeded from the database at startup. There is no log scan on the hot path.
* Admission rule: admitted while `spent < budget`. **Overshoot:** requests admitted concurrently, and streams (whose cost is only known at the end), can push spend past the budget by at most their own cost; the next request is rejected. For the budget-demo key ($0.00001), the first normal-length request costs ≈ $0.000016, so the second is rejected. A very short prompt can cost less than $0.00001, in which case two requests get through. That is correct behaviour.

### Rate limiting

An exact **sliding-window log** per key (requests in the last 60 s). Check-and-admit happens in **one critical section per key** (`synchronized` on that key's deque), so there is no read-then-write race; different keys never contend. A rejection carries `Retry-After` (seconds until the oldest request leaves the window). Cache hits count as requests. Load test: **10 accepted out of a 30-request burst at concurrency 10 against a limit of 10: zero over-admission.**

### Request logs and privacy

One row per data-plane request, including every rejection, with the fields required by `DATA\\\_MODEL.md`, plus `team`, `http\\\_status`, `upstream\\\_latency\\\_ms`, `stream` and `error`. **Prompt and response bodies are not stored in the log**, a deliberate privacy choice. The only prompt text kept is in `cache\\\_entries` (needed for re-embedding), which is TTL-bound and limited to keys that opted into caching. Rejected-auth rows store a masked token (`defi…(25)`), never the raw value. Provider API keys never appear in responses, logs, console output or errors: `ProviderConfig.toString()` masks them, and upstream error bodies are never forwarded.

### Concurrency model

Spring Boot runs on **virtual threads** (`spring.threads.virtual.enabled=true`): one cheap thread per request or stream, with blocking I/O (JDK `HttpClient`, JDBC) and no reactive plumbing. Shared state is limited to per-key deques (limiter), `ConcurrentHashMap` counters (budget), copy-on-write cache buckets and single-statement atomic SQL.

\---

## 7\. Verification

The full report, with raw output, is in [`docs/VERIFICATION\\\_REPORT.md`](docs/VERIFICATION_REPORT.md). Summary:

|Check|Result|
|-|-|
|`smoke\\\_test.py` (search key and free-tier key)|**18 passed, 0 warnings, 0 failed** (both paraphrase pairs hit)|
|`load\\\_test.py` (30 requests, concurrency 10, limit 10)|**10 accepted, 20 rate-limited, zero over-admission**|
|Accounting reconciliation|usage API = client totals exactly: 10 requests, 120 + 259 tokens, $0.0001734|
|Routing eval|**20/20 = 100%** (length baseline 55%); hold-out 12/12|
|Failover drill|alpha down → beta, `x-prism-fallback: true`; alpha 3 s slow → beta in ≈ 2.0 s; alpha 30% flaky → all succeed via retries; restore → primary immediately|
|Gateway-added latency|≈ 0.3 ms avg, p95 1 ms (in-memory store; add the DB write, typically 1–3 ms)|
|Unit tests|33 framework-free tests (cost, limiter concurrency, cache decisions and isolation, failover, routing, end-to-end gateway with a fake provider, concurrent accounting), plus an H2 store test and a Spring context test|

Run them yourself:

```bash
cd backend \\\&\\\& mvn test                  # unit + integration tests
python3 scripts/smoke\\\_test.py --url http://localhost:8080 --key prism-sk-search-1a2b3c
python3 scripts/load\\\_test.py  --url http://localhost:8080 --key prism-sk-free-7g8h9i --requests 30 --concurrency 10 --rpm-limit 10
curl -s -H 'X-Admin-Token: prism-admin-demo' "http://localhost:8080/admin/usage?key=prism-sk-free-7g8h9i\\\&from=<ISO time just before the burst>"
python3 scripts/routing\\\_eval.py
```

Failure injection on the mocks: `curl -X POST localhost:9001/admin/config -d '{"mode":"down"}'` (or `{"mode":"ok","latency\\\_ms":3000}`, `{"fail\\\_rate":0.3}`, `{"mode":"ok","fail\\\_rate":0,"latency\\\_ms":0}`), or use the buttons on the console's **Providers \& failover** page.

\---

## 8\. Configuration

|Variable|Default|Purpose|
|-|-|-|
|`PRISM\\\_DATA\\\_DIR`|`../data` (then `./data`)|Folder with the JSON data files|
|`PRISM\\\_DB\\\_URL` / `PRISM\\\_DB\\\_USER` / `PRISM\\\_DB\\\_PASSWORD`|H2 file `./prism-data/prism`|JDBC database (Docker: PostgreSQL)|
|`PRISM\\\_ADMIN\\\_TOKEN`|`prism-admin-demo`|Admin API token|
|`PRISM\\\_PROVIDER\\\_<NAME>\\\_BASE\\\_URL`|from `gateway\\\_config.json`|Override a provider URL (Docker uses `http://mock-alpha:9001/v1`)|
|`PRISM\\\_PROVIDER\\\_<NAME>\\\_API\\\_KEY`|from `gateway\\\_config.json`|Provider secret; keep real keys out of git|
|`PRISM\\\_UPSTREAM\\\_TIMEOUT\\\_MS`|`0` (use config: 2000)|Per-call upstream timeout|
|`PRISM\\\_STREAM\\\_IDLE\\\_TIMEOUT\\\_MS`|`15000`|Mid-stream silence before the stream is aborted|
|`PRISM\\\_CACHE\\\_TTL\\\_HOURS` / `PRISM\\\_CACHE\\\_MAX\\\_ENTRIES`|`24` / `500`|Cache eviction|
|`PRISM\\\_CORS\\\_ORIGINS`|`http://localhost:5173,http://localhost:3000`|Browser origins allowed to call the gateway directly|
|`PORT`|`8080`|HTTP port|

Retry, degradation thresholds and aliases live in `data/gateway\\\_config.json`.

\---

## 9\. Known limitations

* **Single instance.** The rate limiter, month-to-date budget counters and cache index are in-process. Running several replicas would need Redis (atomic `INCR`/Lua sliding window) or database-backed counters. Logs and usage are already in the shared database.
* **Budget overshoot** by in-flight requests and streams, bounded by their own cost (see Metering and budgets). There is no pre-authorisation or reservation of estimated cost.
* **Lexical embedder:** it misses paraphrases with no shared vocabulary that its synonym table doesn't cover (e.g. "How do I get into my account?" vs "I can't log in"), and it ignores word order. Swap in a neural `Embedder` for production.
* **Heuristic router:** it can be fooled by a hard task phrased as a lookup ("What is the time complexity of Fibonacci heap decrease-key and why?") or an easy task with hard-sounding words. An LLM judge or an embedding classifier trained on more labeled data would generalize better. Accuracy on the provided set is optimistic because I tuned against it.
* `tokens\\\_per\\\_minute` from the seed data is stored but not enforced (Good To Have).
* No key-management API. Keys are seeded from `seed\\\_keys.json`; edit the `virtual\\\_keys` table or the seed file plus a fresh DB to change them.
* The admin plane uses a single shared token: fine for a demo, not for production (use OIDC or per-operator keys).
* Streaming responses without `usage` in their final chunk are metered at 0 tokens (flagged in the log's `error` field). The adapter requests `stream\\\_options.include\\\_usage` from OpenAI-style providers to avoid this.

\---

## 10\. Project layout

```
prism-gateway/
├── backend/                          Spring Boot gateway (Maven)
│   ├── pom.xml · Dockerfile
│   └── src/main/java/com/prism/
│       ├── PrismApplication.java
│       ├── web/          controllers, Spring wiring, admin auth, CORS
│       ├── gateway/      ChatGateway (data plane), AdminService, PrismGateway (assembly)
│       ├── routing/      ModelCatalog, DifficultyClassifier, RoutingEval(+Cli)
│       ├── provider/     ProviderAdapter, OpenAiCompatibleAdapter, FailoverExecutor, health
│       ├── cache/        SemanticCache, CachePolicy, LexicalEmbedder, SparseVector
│       ├── ratelimit/ budget/ metering/ tenant/ config/ store/
│   └── src/test/java/com/prism/      unit + integration tests, fakes
├── frontend/                         React + Vite ops console (Dockerfile, nginx.conf)
├── data/                             provided data + gateway\\\_config.json + hold-out eval
├── scripts/                          provided mock/smoke/load scripts + routing\\\_eval.py + demo.sh
├── docker/mock-provider.Dockerfile
├── docker-compose.yml
└── docs/  VERIFICATION\\\_REPORT.md ·screenshots· assignment/
```

