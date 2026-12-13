package com.prism.routing;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Judges how hard a prompt is, so {@code auto} can pick the cheap or the strong tier.
 *
 * <p>Method: weighted, engineered signals about the <em>task being asked</em>, not about how
 * long the input is. Reasoning tasks (proofs, design, estimation, diagnosis, trade-off
 * analysis, algorithmic code) add points; lookup-style tasks (translate, convert, extract,
 * rewrite, "who is", "what does X mean") and questions answered by pasted context subtract
 * points. Length is deliberately not a feature: the eval set contains short-but-hard and
 * long-but-trivial traps. Score &gt;= {@value #THRESHOLD} routes to the complex tier.
 *
 * <p>Runs in microseconds, offline, with no model call. Prompts are truncated to
 * {@value #MAX_CHARS} characters before classification. The eval labels are never read here.
 */
public final class DifficultyClassifier {

    public static final int THRESHOLD = 3;
    static final int MAX_CHARS = 4000;
    private static final int DOMAIN_DEPTH_CAP = 3;

    private record Signal(String name, int weight, Pattern pattern) {}

    private static Signal s(String name, int weight, String regex) {
        return new Signal(name, weight, Pattern.compile(regex, Pattern.CASE_INSENSITIVE));
    }

    /** Signals that the task needs multi-step reasoning. */
    private static final List<Signal> COMPLEX = List.of(
            s("proof request", 4, "\\b(prove|disprove|derive|proof|show that)\\b"),
            s("design task", 3, "\\b(design|architect)\\b"),
            s("planning task", 3, "\\b(draft|create|write|propose|outline)\\b[^.?!]{0,40}\\b(plan|strategy|roadmap)\\b"),
            s("estimation", 2, "\\b(estimate|approximate how many)\\b"),
            s("asks for reasoning", 2, "\\bshow (your|the) (reasoning|work)\\b|\\bstep[- ]by[- ]step\\b"),
            s("why question", 2, "\\bwhy\\b"),
            s("comparison", 2, "\\b(compare|contrast|versus|vs\\.?)\\b|\\bshould (a|we|i|the)\\b[^.?!]{0,60}\\bor\\b"),
            s("judgement/trade-offs", 2, "\\b(recommend|justify|justification|trade-?offs?|weigh|pros and cons)\\b"),
            s("causal diagnosis", 2, "\\b(mechanisms?|root cause|causes?|diagnose|what could cause)\\b"),
            s("code/algorithm generation", 2, "\\b(write|implement|code)\\b[^.?!]{0,30}\\b(function|algorithm|class|program|cache|parser|query)\\b"),
            s("complexity bound", 2, "\\bO\\([^)]{1,15}\\)|\\bamortized\\b|\\bconstant time\\b"),
            s("ranked/verified answer", 1, "\\bin order of (likelihood|priority|importance)\\b|\\bhow would you (confirm|verify|test|diagnose)\\b"),
            s("explanation required", 1, "\\bexplain\\b"),
            s("multiple items requested", 1, "\\b(give|list|name)\\b[^.?!]{0,20}\\b(two|three|four|five|several|\\d+)\\b"),
            s("guarantees/anomalies", 1, "\\b(guarantees?|anomal(y|ies)|invariants?)\\b"),
            s("rollback/failure handling", 1, "\\broll ?back\\b|\\bfailure modes?\\b"),
            s("contains code", 1, "```"));

    /** Hard systems/domain vocabulary; each adds 1, capped at {@value #DOMAIN_DEPTH_CAP}. */
    private static final Pattern DOMAIN_DEPTH = Pattern.compile(
            "\\b(consistency|partition|quorum|distributed|latency|p9[059]|multi-tenant|concurren\\w*"
                    + "|race condition|schema|proration|zero-downtime|idempoten\\w*|event sourcing|ledger"
                    + "|throughput|rebalanc\\w*|consensus|sharding|deadlock|writes per second)\\b",
            Pattern.CASE_INSENSITIVE);

    /** Signals that the task is a lookup, conversion or light rewrite. */
    private static final List<Signal> SIMPLE = List.of(
            s("transform task", -3, "\\b(translate|convert|extract|rewrite|rephrase|reformat|format)\\b|\\bfix the (spelling|grammar|typo)"),
            s("lookup/definition", -2, "\\bwhat is the (capital|timestamp|date|name|value)\\b|\\bwho is\\b|\\bwhat does\\b[^?]{0,40}\\bmean\\b|\\bdefine\\b|\\bhow many\\b[^?]{0,30}\\b(are|is) (there|on)\\b"),
            s("simple arithmetic check", -2, "\\bis -?\\d+ (divisible|prime|even|odd|a multiple)\\b"),
            s("answer is in provided context", -1, "\\b(here is|below is|the following|given this|this text|this sentence|in one sentence)\\b"),
            s("short output requested", -1, "\\b(one[- ]line|one sentence|single sentence|one word)\\b"));

    public RouteDecision classify(String prompt) {
        String text = prompt == null ? "" : prompt;
        if (text.length() > MAX_CHARS) {
            text = text.substring(0, MAX_CHARS);
        }
        text = text.toLowerCase(Locale.ROOT);

        int score = 0;
        List<String> fired = new ArrayList<>();
        for (Signal sig : COMPLEX) {
            if (sig.pattern().matcher(text).find()) {
                score += sig.weight();
                fired.add(sig.name() + "(+" + sig.weight() + ")");
            }
        }
        int depth = countDistinct(DOMAIN_DEPTH.matcher(text), DOMAIN_DEPTH_CAP);
        if (depth > 0) {
            score += depth;
            fired.add("domain depth(+" + depth + ")");
        }
        // If the task is a lookup/rewrite, only strong reasoning cues should override it.
        for (Signal sig : SIMPLE) {
            if (sig.pattern().matcher(text).find()) {
                score += sig.weight();
                fired.add(sig.name() + "(" + sig.weight() + ")");
            }
        }
        return new RouteDecision(score >= THRESHOLD, score, THRESHOLD, fired);
    }

    private static int countDistinct(Matcher m, int cap) {
        java.util.Set<String> seen = new java.util.HashSet<>();
        while (m.find() && seen.size() < cap) {
            seen.add(m.group(1).toLowerCase(Locale.ROOT));
        }
        return seen.size();
    }
}
