#!/usr/bin/env python3
"""One-command routing eval for the Prism `auto` router. Zero dependencies.

Sends every prompt in a labeled JSONL file to the gateway's classifier endpoint
(POST /admin/routing/classify - classification only, no upstream call) and scores
the decisions. The labels stay in this script; the gateway never sees them.

    python3 scripts/routing_eval.py                       # data/routing_eval.jsonl
    python3 scripts/routing_eval.py --file data/routing_eval_holdout.jsonl
    python3 scripts/routing_eval.py --json > routing_eval_report.json

Exit code 1 if accuracy is below --min-accuracy (default 0.8).
"""
import argparse
import json
import os
import sys
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))


def classify(url, token, prompt):
    req = urllib.request.Request(
        url.rstrip("/") + "/admin/routing/classify",
        data=json.dumps({"prompt": prompt}).encode(),
        headers={"Content-Type": "application/json", "X-Admin-Token": token},
        method="POST",
    )
    with urllib.request.urlopen(req, timeout=10) as resp:
        return json.loads(resp.read())


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--url", default="http://localhost:8080")
    p.add_argument("--token", default=os.environ.get("PRISM_ADMIN_TOKEN", "prism-admin-demo"))
    p.add_argument("--file", default=os.path.join(HERE, "..", "data", "routing_eval.jsonl"))
    p.add_argument("--min-accuracy", type=float, default=0.8)
    p.add_argument("--json", action="store_true", help="print only the JSON report")
    args = p.parse_args()

    cases, correct, baseline_correct = [], 0, 0
    with open(args.file) as f:
        for line in f:
            if not line.strip():
                continue
            case = json.loads(line)
            d = classify(args.url, args.token, case["prompt"])
            ok = d["tier"] == case["expected_tier"]
            correct += ok
            baseline = "smart" if len(case["prompt"].split()) > 20 else "fast"
            baseline_correct += baseline == case["expected_tier"]
            cases.append({"id": case["id"], "expected": case["expected_tier"], "actual": d["tier"],
                          "correct": ok, "reason": d["reason"]})

    total = len(cases)
    report = {"file": os.path.basename(args.file), "total": total, "correct": correct,
              "accuracy": round(correct / total, 3) if total else 0,
              "length_baseline_accuracy": round(baseline_correct / total, 3) if total else 0,
              "cases": cases}
    if args.json:
        print(json.dumps(report, indent=2))
    else:
        print(f"{'id':10} {'expected':8} {'actual':8} {'ok':3} reason")
        for c in cases:
            print(f"{c['id']:10} {c['expected']:8} {c['actual']:8} {'yes' if c['correct'] else 'NO':3} {c['reason']}")
        print(f"\naccuracy: {correct}/{total} = {report['accuracy']:.1%}   "
              f"(length-only baseline: {report['length_baseline_accuracy']:.1%})")
    sys.exit(0 if report["accuracy"] >= args.min_accuracy else 1)


if __name__ == "__main__":
    main()
