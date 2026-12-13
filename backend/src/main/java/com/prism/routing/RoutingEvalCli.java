package com.prism.routing;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.nio.file.Path;

/**
 * One-command routing eval, no gateway or upstream needed:
 * <pre>mvn -q compile exec:java -Dexec.args="../data/routing_eval.jsonl"</pre>
 * Prints a per-case table followed by the JSON report.
 */
public final class RoutingEvalCli {

    public static void main(String[] args) throws Exception {
        Path file = Path.of(args.length > 0 ? args[0] : "../data/routing_eval.jsonl");
        RoutingEval.Report report = new RoutingEval(new DifficultyClassifier()).run(file);
        System.out.printf("%-10s %-8s %-8s %-4s %s%n", "id", "expected", "actual", "ok", "reason");
        for (RoutingEval.CaseResult c : report.cases()) {
            System.out.printf("%-10s %-8s %-8s %-4s %s%n", c.id(), c.expected(), c.actual(),
                    c.correct() ? "yes" : "NO", c.reason());
        }
        System.out.printf("%naccuracy: %d/%d = %.1f%%   (length-only baseline: %.1f%%)%n%n",
                report.correct(), report.total(), report.accuracy() * 100, report.lengthBaselineAccuracy() * 100);
        ObjectMapper mapper = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT)
                .setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE);
        System.out.println(mapper.writeValueAsString(report));
    }
}
