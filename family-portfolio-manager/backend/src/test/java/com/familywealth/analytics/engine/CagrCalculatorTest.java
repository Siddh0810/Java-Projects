package com.familywealth.analytics.engine;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class CagrCalculatorTest {
    private final CagrCalculator cagr = new CagrCalculator();

    @Test
    void doublingInFiveYears() {
        // 2019-01-01 -> 2024-01-01 is 1826 days
        var r = cagr.calculate(new BigDecimal("100000"), new BigDecimal("200000"),
                LocalDate.parse("2019-01-01"), LocalDate.parse("2024-01-01"));
        assertThat(r).isPresent();
        assertThat(r.get().doubleValue()).isCloseTo(Math.pow(2, 365.0 / 1826) - 1, within(1e-8));
    }

    @Test
    void undefinedCases() {
        assertThat(cagr.calculate(BigDecimal.ZERO, BigDecimal.TEN, LocalDate.now(), LocalDate.now().plusDays(1))).isEmpty();
        assertThat(cagr.calculate(BigDecimal.TEN, BigDecimal.TEN, LocalDate.now(), LocalDate.now())).isEmpty();
    }

    @Test
    void absoluteReturn() {
        assertThat(cagr.absoluteReturn(new BigDecimal("1000"), new BigDecimal("1250")).get()).isEqualByComparingTo("0.25");
    }
}
