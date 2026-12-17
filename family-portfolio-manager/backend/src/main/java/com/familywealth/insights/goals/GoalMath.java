package com.familywealth.insights.goals;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * Goal arithmetic with monthly compounding. Only the conversion of an annual rate to a monthly one needs a 12th
 * root, which BigDecimal cannot take; that one rate is computed in floating point and rounded to 12 decimals. All
 * money is BigDecimal.
 */
public final class GoalMath {
    private GoalMath() {}

    private static final MathContext MC = new MathContext(24, RoundingMode.HALF_EVEN);
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    public enum Status { ON_TRACK, BEHIND, DUE, NO_INVESTMENTS }

    /** A SIP counted towards the goal: monthly amount (already scaled by the goal's share) and when it stops (null = runs on). */
    public record Sip(BigDecimal monthly, LocalDate endDate) {}

    public record Projection(int months, BigDecimal targetFuture, BigDecimal corpus, BigDecimal projected, BigDecimal shortfall,
                             BigDecimal extraMonthlySip, BigDecimal lumpsumToday, BigDecimal fundedPct, Status status) {}

    /** (1 + annual)^(1/12) − 1, as a rate (not money). */
    public static BigDecimal monthlyRate(BigDecimal annualPct) {
        double a = annualPct.doubleValue() / 100.0;
        return new BigDecimal(Math.pow(1.0 + a, 1.0 / 12.0) - 1.0).setScale(12, RoundingMode.HALF_EVEN);
    }

    static BigDecimal grow(BigDecimal monthly, int months) {
        return BigDecimal.ONE.add(monthly).pow(months, MC);
    }

    /** Value after n months of paying {@code monthly} at the start of each month. */
    static BigDecimal annuity(BigDecimal monthly, BigDecimal rate, int months) {
        if (months <= 0) return BigDecimal.ZERO;
        if (rate.signum() == 0) return monthly.multiply(BigDecimal.valueOf(months));
        return monthly.multiply(grow(rate, months).subtract(BigDecimal.ONE), MC).divide(rate, MC).multiply(BigDecimal.ONE.add(rate), MC);
    }

    public static Projection project(BigDecimal targetToday, LocalDate targetDate, BigDecimal inflationPct, BigDecimal returnPct,
                                     BigDecimal corpus, List<Sip> sips, LocalDate today) {
        int months = (int) Math.max(0, ChronoUnit.MONTHS.between(today, targetDate));
        BigDecimal infl = monthlyRate(inflationPct), ret = monthlyRate(returnPct);
        BigDecimal target = targetToday.multiply(grow(infl, months), MC);
        BigDecimal projected = corpus.multiply(grow(ret, months), MC);
        for (Sip s : sips) {
            int paying = s.endDate() == null ? months : (int) Math.max(0, Math.min(months, ChronoUnit.MONTHS.between(today, s.endDate())));
            projected = projected.add(annuity(s.monthly(), ret, paying).multiply(grow(ret, months - paying), MC));
        }
        BigDecimal shortfall = target.subtract(projected).max(BigDecimal.ZERO);
        BigDecimal extra = BigDecimal.ZERO, lump = BigDecimal.ZERO;
        if (shortfall.signum() > 0) {
            lump = shortfall.divide(grow(ret, months), MC);
            BigDecimal perRupee = annuity(BigDecimal.ONE, ret, months);
            extra = months == 0 ? shortfall : shortfall.divide(perRupee, MC);
        }
        Status status = months == 0 ? Status.DUE
                : corpus.signum() == 0 && sips.isEmpty() ? Status.NO_INVESTMENTS
                : shortfall.signum() == 0 ? Status.ON_TRACK : Status.BEHIND;
        BigDecimal funded = target.signum() == 0 ? HUNDRED : projected.multiply(HUNDRED).divide(target, 2, RoundingMode.HALF_EVEN).min(HUNDRED);
        return new Projection(months, money(target), money(corpus), money(projected), money(shortfall), money(extra), money(lump), funded, status);
    }

    private static BigDecimal money(BigDecimal v) { return v.setScale(2, RoundingMode.HALF_EVEN); }
}
