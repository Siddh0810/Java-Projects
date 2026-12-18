package com.familywealth.insights;

import com.familywealth.insights.planners.PlannerMath;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/** Expected figures computed independently (a separate float implementation), compared to the paisa where it is exact. */
class PlannerMathTest {
    static BigDecimal d(String s) { return new BigDecimal(s); }

    @Test
    void aLoanRunsToItsEndWithInterestOnTheReducingBalance() {
        var run = PlannerMath.loan(d("3000000"), d("8.5"), d("26035"));
        assertThat(run.months()).isEqualTo(240);
        assertThat(run.paysOff()).isTrue();
        assertThat(run.totalInterest().doubleValue()).isCloseTo(3248210.02, within(0.05));
    }

    @Test
    void prepayingShortensTheLoanAndIsComparedWithInvesting() {
        var p = PlannerMath.prepay(d("3000000"), d("8.5"), d("26035"), d("500000"), d("10"), d("12.5"));
        assertThat(p.with().months()).isEqualTo(162);
        assertThat(p.monthsSaved()).isEqualTo(78);
        assertThat(p.interestSaved().doubleValue()).isCloseTo(1543340.08, within(0.05));
        assertThat(p.investedInstead().doubleValue()).isCloseTo(3363749.97, within(0.05));
        assertThat(p.investGain().doubleValue()).isCloseTo(2505781.23, within(0.05));
        assertThat(p.better()).isIn("PREPAY", "INVEST");
    }

    @Test
    void anEmiBelowTheInterestNeverPaysOff() {
        var run = PlannerMath.loan(d("1000000"), d("12"), d("5000"));          // interest is 10,000 a month
        assertThat(run.paysOff()).isFalse();
        assertThat(PlannerMath.prepay(d("1000000"), d("12"), d("5000"), d("1000"), d("10"), d("12.5")).better()).isEqualTo("EMI_TOO_LOW");
        assertThat(PlannerMath.loan(d("100000"), d("0"), d("10000")).months()).isEqualTo(10);   // no interest
    }

    @Test
    void retirementCorpusNeededProjectedAndHowLongItLasts() {
        var r = PlannerMath.retirement(35, 60, 85, d("50000"), d("6"), d("11"), d("7"), d("2000000"), d("20000"));
        assertThat(r.yearsToRetire()).isEqualTo(25);
        assertThat(r.yearsInRetirement()).isEqualTo(25);
        assertThat(r.monthlyExpenseAtRetirement().doubleValue()).isCloseTo(214593.54, within(0.05));
        assertThat(r.corpusNeeded().doubleValue()).isCloseTo(57402469.87, within(1.0));
        assertThat(r.projectedCorpus().doubleValue()).isCloseTo(56240150.45, within(1.0));
        assertThat(r.shortfall().doubleValue()).isCloseTo(1162319.42, within(2.0));
        assertThat(r.extraMonthlySip().doubleValue()).isCloseTo(799.69, within(0.05));
        assertThat(r.lastsYears()).isEqualByComparingTo("24.4");
        assertThat(r.lastsForLife()).isFalse();
    }

    @Test
    void alreadyRetiredAndEnoughMoney() {
        var r = PlannerMath.retirement(60, 60, 80, d("30000"), d("6"), d("10"), d("7"), d("20000000"), d("0"));
        assertThat(r.yearsToRetire()).isZero();
        assertThat(r.shortfall()).isEqualByComparingTo("0");
        assertThat(r.extraMonthlySip()).isEqualByComparingTo("0");
        assertThat(r.lastsForLife()).isTrue();
        assertThat(PlannerMath.afterFall(d("100000"), d("20"))).isEqualByComparingTo("80000");
        assertThat(PlannerMath.afterFall(d("100000"), d("-10"))).isEqualByComparingTo("110000");
    }
}
