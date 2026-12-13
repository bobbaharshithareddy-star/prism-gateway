#!/usr/bin/env bash
# Walks through the recommended Prism demo flow with curl. Run with the stack up:
#   ./scripts/demo.sh            (pauses between steps; press Enter to continue)
#   NO_PAUSE=1 ./scripts/demo.sh
set -u
GW=${GW:-http://localhost:8080}
ALPHA=${ALPHA:-http://localhost:9001}
SEARCH=prism-sk-search-1a2b3c
RESEARCH=prism-sk-research-4d5e6f
FREE=prism-sk-free-7g8h9i
BUDGET=prism-sk-budget-demo-0j1k2l

step() { printf '\n\033[1;36m== %s\033[0m\n' "$1"; [ -n "${NO_PAUSE:-}" ] || read -r -p "(enter) "; }
chat() { # key model prompt [stream]
  local body
  body=$(printf '{"model":"%s","stream":%s,"messages":[{"role":"user","content":"%s"}]}' "$2" "${4:-false}" "$3")
  curl -sN -D /tmp/prism_h -o /tmp/prism_b "$GW/v1/chat/completions" -H "Authorization: Bearer $1" \
       -H 'Content-Type: application/json' -d "$body"
  grep -i '^HTTP\|^x-prism' /tmp/prism_h | tr -d '\r'
  head -c 400 /tmp/prism_b; echo
}

step "1. Health + both mock providers"
curl -s "$GW/health"; echo; curl -s "$ALPHA/health"; echo; curl -s "${ALPHA%1}2/health"; echo

step "2. Non-streaming request (search key, fast): provider, cache miss, cost"
chat $SEARCH fast "What is a message queue and when should I use one? ($RANDOM)"

step "3. Streaming request (research key: cache off, so always a live upstream stream)"
curl -sN "$GW/v1/chat/completions" -H "Authorization: Bearer $RESEARCH" -H 'Content-Type: application/json' \
  -d '{"model":"fast","stream":true,"messages":[{"role":"user","content":"Explain how server-sent events work."}]}' \
  | grep --line-buffered -o '"content": *"[^"]*"\|\[DONE\]\|"usage": *{[^}]*}'

step "4. Semantic cache: req_cache_a1 (miss), repeat (hit), paraphrase a2 (hit), near-miss a3 (miss)"
chat $SEARCH fast "How do I reset my password on the dashboard?"
chat $SEARCH fast "How do I reset my password on the dashboard?"
chat $SEARCH fast "What are the steps to reset my dashboard password?"
chat $SEARCH fast "How do I reset my two-factor authentication on the dashboard?"

step "5. Smart routing (research key, auto): route_011 proof -> smart, route_006 roster -> fast"
chat $RESEARCH auto "Prove that the square root of 2 is irrational."
chat $RESEARCH auto "Here is our on-call roster for the next two weeks: Monday - Priya, Tuesday - Chen, Wednesday - Amara, Thursday - Diego, Friday - Fatima, Saturday - Lukas, Sunday - Mei, next Monday - Tom, next Tuesday - Sara, next Wednesday - Ravi, next Thursday - Ana, next Friday - Kofi, next Saturday - Elif, next Sunday - Jonas. Who is on call this Thursday?"
python3 "$(dirname "$0")/routing_eval.py" --url "$GW" | tail -1

step "6. Rate limit: 15 concurrent requests on the free-tier key (10 rpm)"
for i in $(seq 1 15); do
  curl -s -o /dev/null -w '%{http_code}\n' "$GW/v1/chat/completions" -H "Authorization: Bearer $FREE" \
    -H 'Content-Type: application/json' \
    -d "{\"model\":\"fast\",\"messages\":[{\"role\":\"user\",\"content\":\"burst $i $RANDOM\"}]}" &
done | sort | uniq -c; wait

step "7. Budget: budget-demo key, first request consumes the budget, second is rejected
   (budgets are monthly and persisted: on a re-run both are rejected until you reset the DB)"
chat $BUDGET fast "What is a message queue and when should I use one?"
chat $BUDGET fast "What is a message queue and when should I use one?"

step "8. Failover: take alpha down, same request is served by beta with x-prism-fallback: true"
curl -s -X POST "$ALPHA/admin/config" -d '{"mode":"down"}'; echo
chat $RESEARCH fast "Failover drill ($RANDOM)"
echo "-- alpha slow (3s): gateway times out at 2s and falls back"
curl -s -X POST "$ALPHA/admin/config" -d '{"mode":"ok","latency_ms":3000}'; echo
time chat $RESEARCH fast "Slow provider drill ($RANDOM)"
echo "-- restore alpha: traffic returns to the primary"
curl -s -X POST "$ALPHA/admin/config" -d '{"mode":"ok","latency_ms":0,"fail_rate":0}'; echo
chat $RESEARCH fast "Back to primary ($RANDOM)"

step "9. Usage API + recent logs"
curl -s "$GW/admin/usage?key=$SEARCH" -H 'X-Admin-Token: prism-admin-demo'; echo
curl -s "$GW/admin/logs?limit=3" -H 'X-Admin-Token: prism-admin-demo' | head -c 900; echo
echo -e "\nOpen the console: http://localhost:3000 (Docker) or http://localhost:5173 (npm run dev)"
