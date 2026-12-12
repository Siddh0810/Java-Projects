package com.familywealth.analytics.engine;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

/**
 * Point-to-point compound annual growth rate: (end/start)^(365/days) - 1.
 * Only meaningful when there are no intermediate external cash flows (use XIRR otherwise).
 * Returns empty when undefined (non-positive values, zero/negative period).
 */
public final class CagrCalculator {

    public Optional<BigDecimal> calculate(BigDecimal startValue, BigDecimal endValue, LocalDate start, LocalDate end) {
        if (startValue == null || endValue == null || startValue.signum() <= 0 || endValue.signum() < 0) return Optional.empty();
        long days = ChronoUnit.DAYS.between(start, end);
        if (days <= 0) return Optional.empty();
        double ratio = endValue.divide(startValue, MathContext.DECIMAL128).doubleValue();
        double cagr = Math.pow(ratio, 365.0 / days) - 1;
        if (Double.isNaN(cagr) || Double.isInfinite(cagr)) return Optional.empty();
        return Optional.of(new BigDecimal(cagr, MathContext.DECIMAL64).setScale(8, RoundingMode.HALF_EVEN));
    }

    /** Simple absolute return (end - start) / start, as a fraction. */
    public Optional<BigDecimal> absoluteReturn(BigDecimal invested, BigDecimal value) {
        if (invested == null || value == null || invested.signum() <= 0) return Optional.empty();
        return Optional.of(value.subtract(invested).divide(invested, MathContext.DECIMAL128).setScale(8, RoundingMode.HALF_EVEN));
    }
}
