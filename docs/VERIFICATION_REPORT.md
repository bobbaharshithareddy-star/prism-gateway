# Prism — New Verification Report

> **How these numbers were produced.** They come from the gateway engine (`ChatGateway` and
> every component behind it, exactly as in `backend/src/main`) running against the two
> provided mock providers on one machine. The provided `smoke_test.py`, `load_test.py` and the
> routing eval were run unmodified. The HTTP layer for this run was a thin JDK HTTP server
> instead of Spring/Tomcat, with an in-memory store instead of PostgreSQL. **Before you submit,
> re-run every command below against `docker compose up` or the IntelliJ run and paste in your
> own output**; the commands are given in each section. Expect the same pass/fail results, and
> latency a few milliseconds higher because of the database writes.

Environment: Java 21, mock providers `alpha` (:9001) and `beta` (:9002), gateway on :8080.

---

## 1. Smoke test — all PASS ![Smoke test result](screenshots/smoke-test-result.png&smoke-test-result_.png)
![Console after the smoke test](screenshots/smoke-test-overview.png)

```
$ python3 scripts/smoke_test.py --url http://localhost:8080 --key prism-sk-search-1a2b3c --model fast
[1] Non-streaming completion + header contract
  PASS  returns 200  (got 200)
  PASS  body has choices and usage
  PASS  header x-prism-provider present  (alpha/alpha-small)
  PASS  header x-prism-cache present  (miss)
  PASS  header x-prism-cost-usd present  (0.0000135)
  PASS  first request is a cache miss  (miss)

[2] Streaming
  PASS  returns 200  (got 200)
  PASS  content-type is text/event-stream  (text/event-stream)
  PASS  received multiple SSE chunks  (20 data lines)
  PASS  stream ends with [DONE]

[3] Auth
  PASS  invalid key rejected with 401/403  (got 401)

[4] Unknown model
  PASS  unknown model rejected with 4xx  (got 404)
  PASS  error body explains the problem  ({'error': {'message': "The model 'no-such-model-xyz' does not exist. Available m)

[5] Semantic cache: exact repeat
  PASS  identical repeat is a cache hit  (hit)

[6] Semantic cache: paraphrases (each pair soft; at least one pair must hit)
  PASS  pair A paraphrase is a cache hit  (hit)
  PASS  pair B paraphrase is a cache hit  (hit)
  PASS  matching is semantic, not exact-only (at least one pair hit)

[7] Semantic cache: unrelated prompt
  PASS  unrelated prompt is a cache miss  (miss)

==================================================
  18 passed, 0 warnings, 0 failed
```

The same result (18/0/0) was obtained with the free-tier key (`--key prism-sk-free-7g8h9i`, threshold 0.85).

**No WARNs.** Both paraphrase pairs hit. The cache threshold is per key: search 0.92, free-tier 0.85.

## 2. Semantic cache: threshold, embedding, sample pairs

Embedding: offline bag-of-concepts (`LexicalEmbedder`, see README §6). Similarity: cosine.

| Pair | Cosine | search (0.92) | free-tier (0.85) |
|---|---|---|---|
| `req_cache_a1` → `req_cache_a2` (paraphrase) | 1.000 | **hit** | **hit** |
| `req_cache_b1` → `req_cache_b2` (paraphrase) | 0.971 | **hit** | **hit** |
| `req_cache_a1` → `req_cache_a3` (near-miss: password vs 2FA) | 0.667 | miss ✓ | miss ✓ |
| unrelated prompt | 0.000 | miss ✓ | miss ✓ |

Extra checks:
* **Tenant isolation:** the same prompt sent with the search key and then the free-tier key gives `miss` for the second key. The unit test `SemanticCacheTest.neverLeaksAcrossTenantsOrAliases` checks this even at threshold 0.
* **Time-sensitive** `req_no_cache` ("What is the current status of the payments service?"): never cached, `miss` both times.
* **Multi-turn** `req_multiturn` with different earlier turns: `miss` (the context hash differs).
* **Streaming hit:** replayed as paced SSE with `x-prism-cache: hit` and `[DONE]`.

## 3. Load test — zero over-admission, exact reconciliation
![load test result](screenshots/load-test-result.png)
![load test usage result](screenshots/load-test-usage-api.png)
![Overview Console after the load test](screenshots/load-test-overview.png)
![Requests Console filtered to free tier after load test](screenshots/load-test-requests.png)

```
$ python3 scripts/load_test.py --url http://localhost:8080 --key prism-sk-free-7g8h9i --model fast \
      --requests 30 --concurrency 10 --rpm-limit 10
Bursting 30 requests at concurrency 10 ...

Burst finished in 0.1s
  accepted (200):      10
  rate limited (429):  20
  latency avg/p95 ms:  33 / 46

Client-side accounting totals - compare with your usage API for this key:
  accepted requests:   10
  prompt tokens:       120
  completion tokens:   259
  sum of cost headers: 0.000173 USD (10 of 10 had a numeric header)

Over-admission check OK: 10 accepted <= limit 10.
```

Usage API for the same key and window (`from` = a timestamp taken just before the burst):

```
$ curl -s -H 'X-Admin-Token: prism-admin-demo' \
    "http://localhost:8080/admin/usage?key=prism-sk-free-7g8h9i&from=<timestamp>"
{"key":"prism-sk-free-7g8h9i","team":"free-tier","from":"2026-12-10T18:12:56.879Z","to":"2026-12-10T18:12:58.028883251Z","requests":10,"prompt_tokens":120,"completion_tokens":259,"cost_usd":0.0001734,"cache_hits":0,"rejected":20,"errors":0}
```

| | Client (load_test) | Usage API | Match |
|---|---|---|---|
| Accepted requests | 10 | 10 | ✓ |
| Prompt tokens | 120 | 120 | ✓ |
| Completion tokens | 259 | 259 | ✓ |
| Cost (USD) | 0.000173 (load_test rounds to 6 dp) | 0.0001734 | ✓ exact: the 10 header values and the 10 log rows are the same rounded numbers, so their sums are identical |
| Rejected | 20 × HTTP 429 | 20 `rejected_rate_limit` | ✓ |

Over-admission: **0** (10 accepted against a limit of 10). The concurrency unit test
`SlidingWindowRateLimiterTest.neverOverAdmitsUnderConcurrency` (64 threads released together,
limit 10 → exactly 10) and `ChatGatewayTest.accountingIsExactUnderConcurrency` (100 concurrent
requests: the header sum equals the budget counter equals the log count) cover the same property.

## 4. Routing eval
![routing eval result](screenshots/routing-eval-result.png)
![routing eval console](screenshots/routing-eval-console.png)
![routing eval smarteouting](screenshots/routing-eval-smartrouting-console.png)

```
$ python3 scripts/routing_eval.py          # or: cd backend && mvn -q compile exec:java
id         expected actual   ok  reason
route_001  fast     fast     yes fast (score -2 < 3): lookup/definition(-2)
route_002  fast     fast     yes fast (score -3 < 3): transform task(-3)
route_003  fast     fast     yes fast (score -1 < 3): short output requested(-1)
route_004  fast     fast     yes fast (score -2 < 3): lookup/definition(-2)
route_005  fast     fast     yes fast (score -3 < 3): transform task(-3)
route_006  fast     fast     yes fast (score -3 < 3): lookup/definition(-2), answer is in provided context(-1)
route_007  fast     fast     yes fast (score -3 < 3): lookup/definition(-2), answer is in provided context(-1)
route_008  fast     fast     yes fast (score -4 < 3): transform task(-3), answer is in provided context(-1)
route_009  fast     fast     yes fast (score -2 < 3): simple arithmetic check(-2)
route_010  fast     fast     yes fast (score -4 < 3): transform task(-3), answer is in provided context(-1)
route_011  smart    smart    yes smart (score 4 >= 3): proof request(+4)
route_012  smart    smart    yes smart (score 4 >= 3): estimation(+2), asks for reasoning(+2)
route_013  smart    smart    yes smart (score 8 >= 3): why question(+2), causal diagnosis(+2), multiple items requested(+1), domain depth(+3)
route_014  smart    smart    yes smart (score 9 >= 3): design task(+3), judgement/trade-offs(+2), explanation required(+1), domain depth(+3)
route_015  smart    smart    yes smart (score 6 >= 3): comparison(+2), judgement/trade-offs(+2), domain depth(+2)
route_016  smart    smart    yes smart (score 5 >= 3): code/algorithm generation(+2), complexity bound(+2), explanation required(+1)
route_017  smart    smart    yes smart (score 5 >= 3): explanation required(+1), guarantees/anomalies(+1), domain depth(+3)
route_018  smart    smart    yes smart (score 5 >= 3): planning task(+3), rollback/failure handling(+1), domain depth(+1)
route_019  smart    smart    yes smart (score 5 >= 3): causal diagnosis(+2), ranked/verified answer(+1), domain depth(+2)
route_020  smart    smart    yes smart (score 4 >= 3): proof request(+4)

accuracy: 20/20 = 100.0%   (length-only baseline: 55.0%)
```

Hold-out set (`data/routing_eval_holdout.jsonl`, 12 prompts I wrote): **12/12**; length baseline 33.3%.

**Method:** weighted engineered signals about the requested task (README §6). The traps behave as intended:
short-but-hard prompts (`route_011`, `012`, `013`, `019`, `020`) score through proof, estimation,
diagnosis and *why* signals, while long-but-trivial ones (`route_006`, `007`, `010`) are pulled down by the
lookup/transform and answer-in-pasted-context signals. Length is not a feature.

**Misses:** none on either set. Since I wrote the signals with the provided set visible, 100% is
an optimistic estimate. Known misroutes outside the set: "What is the time complexity of Fibonacci heap
decrease-key and why?" scores 2 (only *why* fires) and goes to `fast`, although it deserves `smart`.

## 5. Failure drill (mock failure injection)
![failure_drill](screenshots/failover-drill.png)

| Injection on `alpha` | Observed (`fast` alias) |
|---|---|
| `{"mode":"down"}` | 200 from `beta/beta-small`, `x-prism-fallback: true`, 0 retries (503 → immediate failover); logged with `fallback=true`. Streaming also falls back (`beta/beta-large` for `smart`) before the first byte. |
| `{"mode":"ok","latency_ms":3000}` | Timeout at 2000 ms, served by beta; **total 2.01 s**, no hang |
| `{"latency_ms":0,"fail_rate":0.3}` | 12/12 succeeded on alpha; `x-prism-retries` 0, 2, 0, 0, 1, 2, 1, 0, … (backoff 200 ms → 400 ms) |
| alpha **and** beta down | 502 `upstream_error` in 10 ms: `All providers failed for 'fast': alpha/alpha-small: unavailable (503); beta/beta-small: unavailable (503)` (no secrets) |
| restore `{"mode":"ok","fail_rate":0}` | next request served by `alpha/alpha-small`, `x-prism-fallback: false` (immediate) |
| stalled mid-stream (upstream sends 2 chunks, then silence) | client receives the 2 chunks, then an error event `stream_interrupted` and `[DONE]`; logged `stream_error` |

## 6. Budget and rejections
![budget-exceeded](screenshots/budget-exceeded.png)

* `prism-sk-budget-demo-0j1k2l`: 1st request **200** (cost ≈ $0.000016 > $0.00001 budget), 2nd **402 `budget_exceeded`**:
  `Monthly budget of $0.00001 exhausted for this key (spent $0.0000161 this month).` Logged as `rejected_budget`.
* Free-tier burst of 15: `10 × 200, 5 × 429 rate_limit_exceeded` with `Retry-After`.
* `smart` with the search key → 403 `model_not_allowed`; `no-such-model-xyz` → 404 `not_found_error`; empty messages → 400; bad key → 401. Every rejection appears in `/admin/logs` and in the console.

## 7. Streaming honesty

Arrival times (ms since request start) of each `data:` line for a live stream through the gateway:
`17, 17, 36, 57, 77, 97, 117, 137, 157, 178, …, 461, 483, 483`. Tokens arrive about every 20 ms (the mock's pacing),
so the gateway is not buffering.

## 8. Gateway-added latency

Measured over 200 sequential non-streaming requests (research key, cache off) as `latency_ms − upstream_latency_ms`
from the request log, i.e. time spent in Prism excluding the provider call:

| | avg | p50 | p95 | max |
|---|---|---|---|---|
| Gateway-added (ms) | 0.29 | 0 | 1 | 4 |
| Client end-to-end (ms) | 4.0 | 3.3 | 7.4 | — |

With PostgreSQL, add the synchronous log and usage writes (typically 1–3 ms on localhost).

## 9. Automated tests

`cd backend && mvn test`:

| Test class | What it proves |
|---|---|
| `CostCalculatorTest` | cost from provider usage × price table, rounding, header format |
| `SlidingWindowRateLimiterTest` | no over-admission with 64 concurrent threads; window sliding; key isolation |
| `SemanticCacheTest` | paraphrase hits, near-miss and unrelated misses, tenant/alias isolation, multi-turn context, TTL, freshness guard |
| `FailoverExecutorTest` | exponential backoff on transient errors, immediate failover on 503, no retry on 4xx, failure summary |
| `DifficultyClassifierTest` | traps, reasons, eval accuracy ≥ 85% and above the length baseline |
| `ChatGatewayTest` | header contract, all rejection types, budget demo, rate limit, cache hit = $0, failover and recovery, all-down 502 without secrets, auto routing, streaming metering, exact accounting under 100 concurrent requests |
| `JdbcGatewayStoreTest` | the real SQL on H2 (PostgreSQL mode): seeding, usage totals, atomic monthly increments, cache persistence and expiry |
| `PrismApplicationTests` | full Spring context: 401 with headers, admin token, eval endpoint |

## 10. Known limitations

See README §9: single-instance limiter and counters, bounded budget overshoot, the lexical embedder's
vocabulary limits, heuristic router limits, TPM not enforced, single admin token.
