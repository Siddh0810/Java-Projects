package com.familywealth.common.money;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;

/**
 * Central precision and rounding policy. Every financial calculation must use these constants.
 * <ul>
 *   <li>Stored money amounts: scale 4 (reported at 2), HALF_EVEN (banker's rounding) to avoid bias.</li>
 *   <li>Quantities/units: scale 8 (covers fractional MF units and fractional US shares).</li>
 *   <li>Prices/NAV: scale 8.</li>
 *   <li>Intermediate ratios: DECIMAL128 (34 significant digits).</li>
 * </ul>
 * float/double are never used for money.
 */
public final class FinancialMath {
    public static final int MONEY_SCALE = 4;
    public static final int REPORT_MONEY_SCALE = 2;
    public static final int QUANTITY_SCALE = 8;
    public static final int PRICE_SCALE = 8;
    public static final int RATIO_SCALE = 10;
    public static final RoundingMode ROUNDING = RoundingMode.HALF_EVEN;
    public static final MathContext MC = MathContext.DECIMAL128;

    private FinancialMath() {}

    public static BigDecimal money(BigDecimal v) {
        return v == null ? null : v.setScale(MONEY_SCALE, ROUNDING);
    }

    public static BigDecimal report(BigDecimal v) {
        return v == null ? null : v.setScale(REPORT_MONEY_SCALE, ROUNDING);
    }

    public static BigDecimal qty(BigDecimal v) {
        return v == null ? null : v.setScale(QUANTITY_SCALE, ROUNDING);
    }

    public static BigDecimal price(BigDecimal v) {
        return v == null ? null : v.setScale(PRICE_SCALE, ROUNDING);
    }

    public static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    /** value * numerator / denominator, computed at full precision, rounded once to the money scale. */
    public static BigDecimal prorateMoney(BigDecimal value, BigDecimal numerator, BigDecimal denominator) {
        if (denominator.signum() == 0) throw new ArithmeticException("Division by zero in proration");
        return value.multiply(numerator, MC).divide(denominator, MC).setScale(MONEY_SCALE, ROUNDING);
    }

    public static BigDecimal prorateQty(BigDecimal value, BigDecimal numerator, BigDecimal denominator) {
        if (denominator.signum() == 0) throw new ArithmeticException("Division by zero in proration");
        return value.multiply(numerator, MC).divide(denominator, MC).setScale(QUANTITY_SCALE, ROUNDING);
    }

    public static BigDecimal divide(BigDecimal a, BigDecimal b, int scale) {
        if (b == null || b.signum() == 0) return null;
        return a.divide(b, MC).setScale(scale, ROUNDING);
    }

    /** Percentage (a/b*100) at 4 decimals, or null when undefined. */
    public static BigDecimal percent(BigDecimal a, BigDecimal b) {
        if (a == null || b == null || b.signum() == 0) return null;
        return a.multiply(BigDecimal.valueOf(100)).divide(b.abs(), MC).setScale(4, ROUNDING);
    }

    public static boolean isZero(BigDecimal v) {
        return v == null || v.signum() == 0;
    }
}
