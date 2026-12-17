package com.familywealth.insights.costs;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.Locale;

/** What a fund's expense ratio costs, and what a regular plan costs over the direct plan of the same scheme. */
public final class CostMath {
    private CostMath() {}

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final MathContext MC = new MathContext(20, RoundingMode.HALF_EVEN);

    public enum Plan { DIRECT, REGULAR, UNKNOWN }

    /** From the instrument's plan type, else its name ("... Direct Plan - Growth"). */
    public static Plan plan(String planType, String name) {
        if ("DIRECT".equals(planType)) return Plan.DIRECT;
        if ("REGULAR".equals(planType)) return Plan.REGULAR;
        String n = name == null ? "" : name.toUpperCase(Locale.ROOT);
        if (n.contains("DIRECT")) return Plan.DIRECT;
        if (n.contains("REGULAR")) return Plan.REGULAR;
        return Plan.UNKNOWN;
    }

    /** Rupees a year at the current value. */
    public static BigDecimal annualCost(BigDecimal value, BigDecimal terPct) {
        return value.multiply(terPct).divide(HUNDRED, 2, RoundingMode.HALF_EVEN);
    }

    /**
     * How much more the investment would be worth after {@code years} in the direct plan than in the regular plan,
     * at the same gross return: value × [(1 + r − ter_direct)^n − (1 + r − ter_regular)^n].
     */
    public static BigDecimal extraOverYears(BigDecimal value, BigDecimal grossReturnPct, BigDecimal regularTerPct, BigDecimal directTerPct, int years) {
        BigDecimal direct = BigDecimal.ONE.add(grossReturnPct.subtract(directTerPct).divide(HUNDRED, MC)).pow(years, MC);
        BigDecimal regular = BigDecimal.ONE.add(grossReturnPct.subtract(regularTerPct).divide(HUNDRED, MC)).pow(years, MC);
        return value.multiply(direct.subtract(regular), MC).setScale(2, RoundingMode.HALF_EVEN);
    }

    /** Value-weighted average expense ratio. */
    public static BigDecimal weightedTer(java.util.List<BigDecimal[]> valueAndTer) {
        BigDecimal v = BigDecimal.ZERO, c = BigDecimal.ZERO;
        for (BigDecimal[] x : valueAndTer) { v = v.add(x[0]); c = c.add(x[0].multiply(x[1])); }
        return v.signum() == 0 ? null : c.divide(v, 3, RoundingMode.HALF_EVEN);
    }
}
