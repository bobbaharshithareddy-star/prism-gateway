package com.prism.routing;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.prism.support.TestGateway;
import org.junit.jupiter.api.Test;

class DifficultyClassifierTest {

    private final DifficultyClassifier classifier = new DifficultyClassifier();

    @Test
    void shortButHardGoesSmart() {
        assertTrue(classifier.classify("Prove that the square root of 2 is irrational.").complex());
        assertTrue(classifier.classify("Prove or disprove: the sum of any five consecutive integers is divisible by 5.")
                .complex());
    }

    @Test
    void longButTrivialGoesFast() {
        String roster = "Here is our on-call roster for the next two weeks: Monday - Priya, Tuesday - Chen, "
                + "Wednesday - Amara, Thursday - Diego, Friday - Fatima, Saturday - Lukas, Sunday - Mei, next Monday "
                + "- Tom, next Tuesday - Sara. Who is on call this Thursday?";
        assertFalse(classifier.classify(roster).complex());
    }

    @Test
    void reasonListsTheSignals() {
        RouteDecision d = classifier.classify("Prove that the square root of 2 is irrational.");
        assertTrue(d.reason("smart").startsWith("smart (score 4 >= 3)"));
        assertTrue(d.signals().contains("proof request(+4)"));
    }

    @Test
    void beatsLengthBaselineOnProvidedEvalSet() throws Exception {
        RoutingEval.Report r = new RoutingEval(classifier).run(TestGateway.dataDir().resolve("routing_eval.jsonl"));
        assertTrue(r.total() == 20, "eval set has 20 cases");
        assertTrue(r.accuracy() >= 0.85, "accuracy " + r.accuracy());
        assertTrue(r.accuracy() > r.lengthBaselineAccuracy(), "must beat the length-only baseline");
    }

    @Test
    void holdoutSetStaysAccurate() throws Exception {
        RoutingEval.Report r = new RoutingEval(classifier)
                .run(TestGateway.dataDir().resolve("routing_eval_holdout.jsonl"));
        assertTrue(r.accuracy() >= 0.75, "holdout accuracy " + r.accuracy());
    }
}
