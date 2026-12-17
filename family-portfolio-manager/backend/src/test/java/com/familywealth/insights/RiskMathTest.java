package com.familywealth.insights;

import com.familywealth.insights.risk.RiskMath;
import com.familywealth.insights.risk.RiskMath.Point;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntToDoubleFunction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class RiskMathTest {
    static final LocalDate END = LocalDate.of(2026, 12, 15);

    /** One price per calendar day for {@code days} days ending at END. */
    static List<Point> series(int days, IntToDoubleFunction priceOnDay) {
        List<Point> s = new ArrayList<>();
        for (int d = days; d >= 0; d--) s.add(new Point(END.minusDays(d), BigDecimal.valueOf(priceOnDay.applyAsDouble(days - d))));
        return s;
    }

    @Test
    void steadyGrowthHasItsReturnNoDrawdownAndConsistentRollingReturns() {
        // 10% a year compounded daily over two years
        var s = series(730, d -> 100 * Math.pow(1.10, d / 365.0));
        var m = RiskMath.metrics(s, null, END);
        assertThat(m.return1yPct().doubleValue()).isCloseTo(10.0, within(0.1));
        assertThat(m.maxDrawdown1yPct()).isEqualByComparingTo("0");
        assertThat(m.volatility1yPct().doubleValue()).isLessThan(0.5);
        assertThat(m.rolling1y().positivePct()).isEqualByComparingTo("100");
        assertThat(m.cagr3yPct()).isNull();                       // only two years of prices
        assertThat(m.reliable()).isTrue();
    }

    @Test
    void aRecordedSplitIsNotMistakenForACrash() {
        LocalDate ex = END.minusDays(100);
        var raw = series(400, d -> END.minusDays(400 - d).isBefore(ex) ? 1000 : 500);     // 1:2 split, flat price otherwise
        var unadjusted = RiskMath.metrics(RiskMath.clean(raw, List.of()), null, END);
        assertThat(unadjusted.reliable()).isFalse();
        assertThat(unadjusted.note()).contains("35%");
        assertThat(unadjusted.return1yPct()).isNull();
        var adjusted = RiskMath.metrics(RiskMath.clean(raw, List.of(new RiskMath.Adjustment(ex, new BigDecimal("2")))), null, END);
        assertThat(adjusted.reliable()).isTrue();
        assertThat(adjusted.return1yPct()).isEqualByComparingTo("0");
        assertThat(adjusted.maxDrawdown1yPct()).isEqualByComparingTo("0");
    }

    @Test
    void drawdownIsTheLargestFallFromAPeakWithItsDates() {
        // up 100 → 120 over 200 days, then down to 90 by the end (a 25% fall from the peak)
        var s = series(370, d -> d <= 200 ? 100 + 20.0 * d / 200 : 120 - 30.0 * (d - 200) / 170);
        var m = RiskMath.metrics(s, null, END);
        assertThat(m.maxDrawdown1yPct().doubleValue()).isCloseTo(-25.0, within(0.01));
        assertThat(m.drawdownPeak()).isEqualTo(END.minusDays(170));
        assertThat(m.drawdownTrough()).isEqualTo(END);
    }

    @Test
    void betaOfAFundMovingTwiceAsMuchAsTheMarketIsAboutTwo() {
        IntToDoubleFunction market = d -> 100 * (1 + 0.05 * Math.sin(d / 9.0));
        var bench = series(400, market);
        var fund = series(400, d -> 100 * (1 + 0.10 * Math.sin(d / 9.0)));
        var m = RiskMath.metrics(fund, bench, END);
        assertThat(m.beta1y().doubleValue()).isCloseTo(2.0, within(0.15));
        assertThat(m.volatility1yPct().doubleValue()).isGreaterThan(RiskMath.metrics(bench, null, END).volatility1yPct().doubleValue());
    }

    @Test
    void tooLittleHistoryIsSaidPlainly() {
        assertThat(RiskMath.metrics(List.of(new Point(END, BigDecimal.TEN)), null, END).note()).contains("Not enough price history");
        var shortRun = RiskMath.metrics(series(60, d -> 100 + d), null, END);
        assertThat(shortRun.return1yPct()).isNull();
        assertThat(shortRun.note()).contains("Less than a year");
    }
}
