package com.familywealth.analytics.engine;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;

/**
 * Money-weighted annualised return from irregular dated cash flows (Excel XIRR convention, Actual/365).
 * <p>
 * Solves sum(CF_i / (1+r)^((d_i - d_0)/365)) = 0. Root finding uses a bracketed bisection with
 * Newton acceleration so it converges for both very negative and very large returns, and never
 * diverges. Monetary inputs are BigDecimal; the root-finding itself operates on double because the
 * result is a rate (not money) and is rounded to 8 decimal places, well inside double precision.
 */
public final class XirrCalculator {
    private static final double TOLERANCE = 1e-10;
    private static final int MAX_ITERATIONS = 500;
    private static final double LOWER = -0.9999;
    private static final double UPPER = 1.0e6;

    public XirrResult calculate(List<CashFlow> flows) {
        if (flows == null || flows.size() < 2) return XirrResult.unavailable("At least two cash flows are required");
        List<CashFlow> sorted = flows.stream()
                .filter(f -> f.amount().signum() != 0)
                .sorted(Comparator.comparing(CashFlow::date)).toList();
        boolean hasNeg = sorted.stream().anyMatch(f -> f.amount().signum() < 0);
        boolean hasPos = sorted.stream().anyMatch(f -> f.amount().signum() > 0);
        if (!hasNeg || !hasPos) {
            return XirrResult.unavailable("Cash flows must contain at least one investment and one return/valuation");
        }
        LocalDate d0 = sorted.getFirst().date();
        if (sorted.getLast().date().equals(d0)) {
            return XirrResult.unavailable("All cash flows fall on the same date; an annualised return is undefined");
        }
        int n = sorted.size();
        double[] t = new double[n];
        double[] a = new double[n];
        for (int i = 0; i < n; i++) {
            t[i] = ChronoUnit.DAYS.between(d0, sorted.get(i).date()) / 365.0;
            a[i] = sorted.get(i).amount().doubleValue();
        }

        double lo = LOWER, hi = UPPER;
        double fLo = npv(a, t, lo), fHi = npv(a, t, hi);
        if (Double.isNaN(fLo) || Double.isNaN(fHi) || Math.signum(fLo) == Math.signum(fHi)) {
            return XirrResult.unavailable("No annual rate between -99.99% and +100000000% solves these cash flows");
        }
        double r = 0.1;
        int it;
        for (it = 1; it <= MAX_ITERATIONS; it++) {
            double f = npv(a, t, r);
            if (Math.abs(f) < TOLERANCE * scale(a)) break;
            if (Math.signum(f) == Math.signum(fLo)) { lo = r; fLo = f; } else { hi = r; }
            double d = dnpv(a, t, r);
            double newton = d != 0 ? r - f / d : Double.NaN;
            r = (!Double.isNaN(newton) && newton > lo && newton < hi) ? newton : (lo + hi) / 2;
            if (hi - lo < 1e-14) break;
        }
        if (it > MAX_ITERATIONS) return XirrResult.unavailable("XIRR did not converge");
        BigDecimal rate = new BigDecimal(r, MathContext.DECIMAL64).setScale(8, RoundingMode.HALF_EVEN);
        return new XirrResult(rate, null, it);
    }

    private static double scale(double[] a) {
        double s = 0;
        for (double v : a) s = Math.max(s, Math.abs(v));
        return Math.max(1, s);
    }

    private static double npv(double[] a, double[] t, double r) {
        double sum = 0;
        for (int i = 0; i < a.length; i++) sum += a[i] / Math.pow(1 + r, t[i]);
        return sum;
    }

    private static double dnpv(double[] a, double[] t, double r) {
        double sum = 0;
        for (int i = 0; i < a.length; i++) sum -= t[i] * a[i] / Math.pow(1 + r, t[i] + 1);
        return sum;
    }
}
