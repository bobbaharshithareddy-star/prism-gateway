package com.prism.routing;

import java.util.List;

/** Output of the difficulty classifier: the tier, its score, and the signals behind it. */
public record RouteDecision(boolean complex, int score, int threshold, List<String> signals) {

    public RouteDecision {
        signals = List.copyOf(signals);
    }

    /** Human-readable reason stored in the request log, e.g. "smart (score 4 >= 3): proof request(+4)". */
    public String reason(String tier) {
        String why = signals.isEmpty() ? "no difficulty signals" : String.join(", ", signals);
        String cmp = complex ? ">=" : "<";
        return tier + " (score " + score + " " + cmp + " " + threshold + "): " + why;
    }
}
