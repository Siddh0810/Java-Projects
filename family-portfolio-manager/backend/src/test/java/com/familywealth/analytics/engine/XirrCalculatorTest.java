package com.familywealth.analytics.engine;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class XirrCalculatorTest {
    private final XirrCalculator xirr = new XirrCalculator();

    @Test
    @DisplayName("TEST 11: matches Microsoft Excel's documented XIRR example (37.336253%)")
    void excelReferenceExample() {
        var r = xirr.calculate(List.of(
                CashFlow.of("2008-01-01", "-10000"),
                CashFlow.of("2008-03-01", "2750"),
                CashFlow.of("2008-10-30", "4250"),
                CashFlow.of("2009-02-15", "3250"),
                CashFlow.of("2009-04-01", "2750")));
        assertThat(r.available()).isTrue();
        assertThat(r.rate().doubleValue()).isCloseTo(0.373362535, within(1e-6));
    }

    @Test
    @DisplayName("One year, +10% exactly (365-day year)")
    void simpleOneYear() {
        var r = xirr.calculate(List.of(CashFlow.of("2023-01-01", "-1000"), CashFlow.of("2024-01-01", "1100")));
        assertThat(r.rate().doubleValue()).isCloseTo(0.10, within(1e-8));
    }

    @Test
    @DisplayName("SIP with terminal valuation (multiple dated contributions)")
    void sipWithTerminalValue() {
        // 12 monthly contributions of 10,000 then terminal value 1,30,000
        var flows = new java.util.ArrayList<CashFlow>();
        LocalDate start = LocalDate.parse("2023-01-05");
        for (int i = 0; i < 12; i++) flows.add(new CashFlow(start.plusMonths(i), new BigDecimal("-10000")));
        flows.add(new CashFlow(LocalDate.parse("2024-01-05"), new BigDecimal("130000")));
        var r = xirr.calculate(flows);
        assertThat(r.available()).isTrue();
        // NPV at the solved rate must be ~0
        double rate = r.rate().doubleValue();
        double npv = flows.stream().mapToDouble(f -> f.amount().doubleValue()
                / Math.pow(1 + rate, java.time.temporal.ChronoUnit.DAYS.between(start, f.date()) / 365.0)).sum();
        assertThat(npv).isCloseTo(0, within(0.01));
        assertThat(rate).isBetween(0.14, 0.16);
    }

    @Test
    void negativeReturn() {
        var r = xirr.calculate(List.of(CashFlow.of("2023-01-01", "-1000"), CashFlow.of("2024-01-01", "500")));
        assertThat(r.rate().doubleValue()).isCloseTo(-0.5, within(1e-8));
    }

    @Test
    @DisplayName("Unavailable (not zero) when there is no investment/return pair")
    void unavailableCases() {
        assertThat(xirr.calculate(List.of(CashFlow.of("2023-01-01", "-1000"))).available()).isFalse();
        assertThat(xirr.calculate(List.of(CashFlow.of("2023-01-01", "-1000"), CashFlow.of("2024-01-01", "-10"))).available()).isFalse();
        var sameDay = xirr.calculate(List.of(CashFlow.of("2023-01-01", "-1000"), CashFlow.of("2023-01-01", "1100")));
        assertThat(sameDay.available()).isFalse();
        assertThat(sameDay.reason()).isNotBlank();
    }

    @Test
    @DisplayName("Deposits/withdrawals are flows, not returns: withdrawing capital does not inflate XIRR")
    void withdrawalsAreNotReturns() {
        // Invest 1000, withdraw 500 after ~6 months, end value 550 after 1 year -> ~6.7% p.a.
        // A naive (end - start) / start would report -45%, wrongly treating the withdrawal as a loss.
        var r = xirr.calculate(List.of(
                CashFlow.of("2023-01-01", "-1000"),
                CashFlow.of("2023-07-02", "500"),
                CashFlow.of("2024-01-01", "550")));
        assertThat(r.rate().doubleValue()).isBetween(0.06, 0.075);
    }
}
