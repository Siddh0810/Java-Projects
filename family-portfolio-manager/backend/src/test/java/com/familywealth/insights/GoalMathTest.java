package com.familywealth.insights;

import com.familywealth.insights.goals.GoalMath;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/** Expected figures were computed independently (Python, floating point) and must agree to the rupee. */
class GoalMathTest {
    static final LocalDate TODAY = LocalDate.of(2026, 12, 16);
    static final LocalDate IN_10_YEARS = TODAY.plusYears(10);

    static void near(BigDecimal actual, String expected) {
        assertThat(actual.doubleValue()).isCloseTo(Double.parseDouble(expected), within(1.0));
    }

    @Test
    void behindTargetWithTheExtraSipAndLumpsumNeeded() {
        var p = GoalMath.project(new BigDecimal("1000000"), IN_10_YEARS, new BigDecimal("6"), new BigDecimal("10"),
                new BigDecimal("500000"), List.of(), TODAY);
        assertThat(p.months()).isEqualTo(120);
        near(p.targetFuture(), "1790847.70");
        near(p.projected(), "1296871.23");
        near(p.shortfall(), "493976.47");
        near(p.extraMonthlySip(), "2452.01");
        near(p.lumpsumToday(), "190449.31");
        assertThat(p.status()).isEqualTo(GoalMath.Status.BEHIND);
        assertThat(p.fundedPct()).isEqualByComparingTo("72.42");
    }

    @Test
    void aSipThatStopsEarlyKeepsGrowingUntilTheGoal() {
        var p = GoalMath.project(new BigDecimal("100"), IN_10_YEARS, new BigDecimal("6"), new BigDecimal("10"),
                BigDecimal.ZERO, List.of(new GoalMath.Sip(new BigDecimal("5000"), TODAY.plusYears(5))), TODAY);
        near(p.projected(), "621429.30");
        assertThat(p.status()).isEqualTo(GoalMath.Status.ON_TRACK);
        assertThat(p.extraMonthlySip()).isEqualByComparingTo("0");
        assertThat(p.fundedPct()).isEqualByComparingTo("100");
    }

    @Test
    void goalsWithNothingSetAsideOrAlreadyDueAreSaidSo() {
        assertThat(GoalMath.project(new BigDecimal("1000"), IN_10_YEARS, new BigDecimal("6"), new BigDecimal("10"), BigDecimal.ZERO, List.of(), TODAY).status())
                .isEqualTo(GoalMath.Status.NO_INVESTMENTS);
        var due = GoalMath.project(new BigDecimal("1000"), TODAY, new BigDecimal("6"), new BigDecimal("10"), new BigDecimal("400"), List.of(), TODAY);
        assertThat(due.status()).isEqualTo(GoalMath.Status.DUE);
        assertThat(due.shortfall()).isEqualByComparingTo("600");
    }

    @Test
    void monthlyRateCompoundsBackToTheAnnualRate() {
        BigDecimal m = GoalMath.monthlyRate(new BigDecimal("12"));
        assertThat(BigDecimal.ONE.add(m).pow(12).doubleValue()).isCloseTo(1.12, within(1e-9));
    }
}
