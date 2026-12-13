package com.prism.metering;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.prism.config.DataLoader;
import com.prism.config.PricingTable;
import com.prism.support.TestGateway;
import java.math.BigDecimal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CostCalculatorTest {

    private CostCalculator calc;

    @BeforeEach
    void setUp() throws Exception {
        PricingTable pricing = new DataLoader(new ObjectMapper()).loadPricing(TestGateway.dataDir());
        calc = new CostCalculator(pricing);
    }

    @Test
    void usesProviderTokensAndPriceTable() {
        // alpha-small: 0.15 in / 0.60 out per 1M -> 10*0.15 + 20*0.60 = 13.5 per 1M
        assertEquals(new BigDecimal("0.0000135000"), calc.cost("alpha-small", new TokenUsage(10, 20)));
        // alpha-large: 3.00 in / 15.00 out -> 1000*3 + 500*15 = 10500 per 1M
        assertEquals(new BigDecimal("0.0105000000"), calc.cost("alpha-large", new TokenUsage(1000, 500)));
    }

    @Test
    void zeroTokensCostNothing() {
        assertEquals(0, calc.cost("beta-small", TokenUsage.ZERO).signum());
        assertEquals("0", CostCalculator.format(BigDecimal.ZERO));
    }

    @Test
    void headerFormatIsPlainDecimal() {
        assertEquals("0.0000075", CostCalculator.format(new BigDecimal("0.0000075000")));
        assertEquals("0.00000001", CostCalculator.format(new BigDecimal("1E-8")));
    }

    @Test
    void unknownModelIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> calc.cost("gpt-unknown", new TokenUsage(1, 1)));
    }
}
