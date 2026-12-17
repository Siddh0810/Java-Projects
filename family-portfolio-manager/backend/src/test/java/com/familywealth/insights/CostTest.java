package com.familywealth.insights;

import com.familywealth.insights.costs.CostMath;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CostTest {
    @Test
    void recognisesPlansFromTheFieldOrTheName() {
        assertThat(CostMath.plan("DIRECT", "Anything")).isEqualTo(CostMath.Plan.DIRECT);
        assertThat(CostMath.plan(null, "Sample Flexi Cap Fund - Regular Plan - Growth")).isEqualTo(CostMath.Plan.REGULAR);
        assertThat(CostMath.plan(null, "Sample Index Fund Direct Growth")).isEqualTo(CostMath.Plan.DIRECT);
        assertThat(CostMath.plan(null, "Nifty 50 ETF")).isEqualTo(CostMath.Plan.UNKNOWN);
    }

    @Test
    void annualCostAndTheGapBetweenRegularAndDirect() {
        assertThat(CostMath.annualCost(new BigDecimal("1000000"), new BigDecimal("1.50"))).isEqualByComparingTo("15000");
        // 10 lakh for 10 years at 12% gross: direct 0.5% → 1.115^10, regular 1.5% → 1.105^10
        BigDecimal extra = CostMath.extraOverYears(new BigDecimal("1000000"), new BigDecimal("12"), new BigDecimal("1.5"), new BigDecimal("0.5"), 10);
        assertThat(extra).isEqualByComparingTo("255865.98");   // 10,00,000 × (1.115^10 − 1.105^10), checked independently
        assertThat(CostMath.extraOverYears(new BigDecimal("100"), new BigDecimal("12"), new BigDecimal("1"), new BigDecimal("1"), 10)).isEqualByComparingTo("0");
    }

    @Test
    void weightedExpenseRatio() {
        assertThat(CostMath.weightedTer(List.of(new BigDecimal[]{new BigDecimal("300"), new BigDecimal("1.0")},
                new BigDecimal[]{new BigDecimal("100"), new BigDecimal("0.2")}))).isEqualByComparingTo("0.8");
        assertThat(CostMath.weightedTer(List.of())).isNull();
    }
}
