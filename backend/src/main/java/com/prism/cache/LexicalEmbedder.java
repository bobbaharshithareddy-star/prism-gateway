package com.prism.cache;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Documented local substitute for neural embeddings: a normalised bag-of-concepts.
 *
 * <ol>
 *   <li>lower-case; rewrite multi-word phrases to one concept ("money back" -> refund,
 *       "two-factor"/"2fa" -> twofactor, "log in" -> login)</li>
 *   <li>tokenise on [a-z0-9]; drop function words (but keep negations such as "not")</li>
 *   <li>light stemming (plural/-ing/-ed) and a small synonym table (bought/buy -> purchase)</li>
 *   <li>weight: 1.0 for content words, 0.3 for generic "framing" words (steps, policy, way...)
 *       that change how a question is asked but rarely what it is about</li>
 *   <li>L2-normalise; similarity = cosine</li>
 * </ol>
 *
 * Limitations: it only knows the synonyms in its table and has no notion of word order, so
 * it can miss paraphrases with no shared vocabulary and could match prompts that share all
 * content words but differ in structure. Thresholds are per key (seed data: 0.85-0.92).
 */
public final class LexicalEmbedder implements Embedder {

    private static final double GENERIC_WEIGHT = 0.3;
    private static final Pattern TOKEN = Pattern.compile("[a-z0-9]+");

    private static final Map<Pattern, String> PHRASES = new LinkedHashMap<>();

    static {
        phrase("money back|get (?:a |my )?refund|reimburse\\w*|refunds?", " refund ");
        phrase("two[- ]factor(?: authentication)?|2fa|mfa|multi[- ]factor(?: authentication)?", " twofactor ");
        phrase("log ?in|sign ?in", " login ");
        phrase("log ?out|sign ?out", " logout ");
        phrase("sign ?up|register", " signup ");
        phrase("pass ?word|passcode|pwd", " password ");
        phrase("e-?mail", " email ");
        phrase("set ?up", " setup ");
        phrase("how (?:do|can|should) (?:i|we|you)|what are the steps to|steps to|how to|walk me through|guide me through", " ");
    }

    private static void phrase(String regex, String replacement) {
        PHRASES.put(Pattern.compile("\\b(?:" + regex + ")\\b"), replacement);
    }

    private static final Set<String> STOPWORDS = Set.of(
            "a", "an", "the", "and", "or", "but", "if", "then", "so", "of", "to", "in", "on", "at", "by",
            "for", "with", "from", "into", "about", "as", "is", "are", "was", "were", "be", "been", "being",
            "am", "do", "does", "did", "doing", "have", "has", "had", "can", "could", "should", "would",
            "will", "shall", "may", "might", "must", "i", "me", "my", "mine", "we", "our", "us", "you",
            "your", "he", "she", "it", "its", "they", "them", "their", "this", "that", "these", "those",
            "what", "which", "who", "whom", "how", "when", "where", "there", "here", "please", "get",
            "got", "some", "any", "just", "also", "tell", "let", "know", "want", "need", "s", "t");

    private static final Set<String> GENERIC = Set.of(
            "step", "policy", "way", "process", "procedure", "thing", "question", "help", "purchase",
            "use", "make", "work", "explain", "describe", "possible", "able", "best");

    private static final Map<String, String> SYNONYMS = new HashMap<>();

    static {
        syn("purchase", "bought", "buy", "buying", "purchased", "paid", "pay");
        syn("annual", "yearly", "year");
        syn("plan", "subscription", "subscriptions");
        syn("reset", "recover", "recovery", "forgot", "forgotten");
        syn("dashboard", "console", "portal");
        syn("cancel", "cancellation", "cancelling", "canceling", "terminate");
        syn("error", "errors", "failure", "failing");
    }

    private static void syn(String canonical, String... variants) {
        for (String v : variants) {
            SYNONYMS.put(v, canonical);
        }
    }

    @Override
    public SparseVector embed(String text) {
        String t = text == null ? "" : text.toLowerCase(Locale.ROOT);
        for (Map.Entry<Pattern, String> p : PHRASES.entrySet()) {
            t = p.getKey().matcher(t).replaceAll(p.getValue());
        }
        Map<String, Double> weights = new HashMap<>();
        Matcher m = TOKEN.matcher(t);
        while (m.find()) {
            String tok = m.group();
            if (STOPWORDS.contains(tok)) {
                continue;
            }
            String term = SYNONYMS.getOrDefault(tok, stem(tok));
            term = SYNONYMS.getOrDefault(term, term);
            double w = GENERIC.contains(term) ? GENERIC_WEIGHT : 1.0;
            weights.merge(term, w, Math::max);
        }
        return new SparseVector(weights);
    }

    @Override
    public String name() {
        return "lexical-bag-of-concepts-v1";
    }

    static String stem(String w) {
        if (w.length() <= 3 || w.chars().allMatch(Character::isDigit)) {
            return w;
        }
        if (w.endsWith("ies") && w.length() > 4) {
            return w.substring(0, w.length() - 3) + "y";
        }
        if (w.endsWith("ing") && w.length() > 5) {
            return w.substring(0, w.length() - 3);
        }
        if (w.endsWith("ed") && w.length() > 4) {
            return w.substring(0, w.length() - 2);
        }
        if (w.endsWith("s") && !w.endsWith("ss") && !w.endsWith("us") && !w.endsWith("is")) {
            return w.substring(0, w.length() - 1);
        }
        return w;
    }
}
