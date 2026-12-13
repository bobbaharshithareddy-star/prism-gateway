package com.prism.metering;

import com.prism.config.PricingTable;
import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * cost = (prompt_tokens * input_per_1m + completion_tokens * output_per_1m) / 1,000,000,
 * rounded to {@value #SCALE} decimal places. The same rounded value goes into the
 * x-prism-cost-usd header, the request log and the usage totals, so they reconcile exactly.
 */
public final class CostCalculator {

    public static final int SCALE = 10;
    private static final BigDecimal ONE_MILLION = BigDecimal.valueOf(1_000_000);

    private final PricingTable pricing;

    public CostCalculator(PricingTable pricing) {
        this.pricing = pricing;
    }

    public BigDecimal cost(String model, TokenUsage usage) {
        PricingTable.ModelPrice price = pricing.find(model)
                .orElseThrow(() -> new IllegalArgumentException("No price for model " + model));
        BigDecimal input = price.inputPer1m().multiply(BigDecimal.valueOf(usage.promptTokens()));
        BigDecimal output = price.outputPer1m().multiply(BigDecimal.valueOf(usage.completionTokens()));
        return input.add(output).divide(ONE_MILLION, SCALE, RoundingMode.HALF_UP);
    }

    /** Header/JSON form: plain decimal, no exponent, no trailing zeros; "0" for zero. */
    public static String format(BigDecimal cost) {
        if (cost == null || cost.signum() == 0) {
            return "0";
        }
        return cost.stripTrailingZeros().toPlainString();
    }
}
