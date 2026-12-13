package com.prism.routing;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Grades the {@code auto} router against a labeled JSONL file (data/routing_eval.jsonl).
 * The labels are read here, for scoring only; the classifier never sees them.
 */
public final class RoutingEval {

    public record CaseResult(String id, String expected, String actual, boolean correct, int score,
                             String reason, String note) {}

    public record Report(String file, int total, int correct, double accuracy,
                         double lengthBaselineAccuracy, List<CaseResult> cases) {}

    private final DifficultyClassifier classifier;
    private final ObjectMapper mapper = new ObjectMapper();

    public RoutingEval(DifficultyClassifier classifier) {
        this.classifier = classifier;
    }

    public Report run(Path file) throws IOException {
        List<CaseResult> cases = new ArrayList<>();
        int correct = 0;
        int baselineCorrect = 0;
        for (String line : Files.readAllLines(file)) {
            if (line.isBlank()) {
                continue;
            }
            JsonNode node = mapper.readTree(line);
            String prompt = node.path("prompt").asText();
            String expected = node.path("expected_tier").asText();
            RouteDecision d = classifier.classify(prompt);
            String actual = d.complex() ? "smart" : "fast";
            boolean ok = actual.equals(expected);
            correct += ok ? 1 : 0;
            baselineCorrect += lengthBaseline(prompt).equals(expected) ? 1 : 0;
            cases.add(new CaseResult(node.path("id").asText(), expected, actual, ok, d.score(),
                    d.reason(actual), node.path("note").asText()));
        }
        int total = cases.size();
        return new Report(file.getFileName().toString(), total, correct, ratio(correct, total),
                ratio(baselineCorrect, total), cases);
    }

    /** The naive baseline the router must beat: long prompts are "hard". */
    static String lengthBaseline(String prompt) {
        return prompt.split("\\s+").length > 20 ? "smart" : "fast";
    }

    private static double ratio(int a, int b) {
        return b == 0 ? 0 : Math.round(1000.0 * a / b) / 1000.0;
    }
}
