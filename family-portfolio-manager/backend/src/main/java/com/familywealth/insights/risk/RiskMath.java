package com.familywealth.insights.risk;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.*;

/**
 * Return and risk statistics from a price series. These are rates and ratios, not money, so they are computed in
 * floating point (square roots, variances) and returned as percentages rounded to 2 decimals.
 */
public final class RiskMath {
    private RiskMath() {}

    public record Point(LocalDate date, BigDecimal price) {}

    /** A corporate action from the ledger: prices before {@code exDate} are divided by {@code factor}. */
    public record Adjustment(LocalDate exDate, BigDecimal factor) {}

    public record Rolling(int periods, BigDecimal minPct, BigDecimal medianPct, BigDecimal maxPct, BigDecimal positivePct) {}

    public record Metrics(LocalDate from, LocalDate to, int points, BigDecimal return1yPct, BigDecimal cagr3yPct, BigDecimal volatility1yPct,
                          BigDecimal maxDrawdown1yPct, LocalDate drawdownPeak, LocalDate drawdownTrough, Rolling rolling1y,
                          BigDecimal beta1y, boolean reliable, String note) {}

    /** One price per day (the last one), adjusted for splits and bonuses so a 1:2 split is not a 50% fall. */
    public static List<Point> clean(List<Point> raw, List<Adjustment> adjustments) {
        TreeMap<LocalDate, BigDecimal> byDay = new TreeMap<>();
        for (Point p : raw) if (p.price() != null && p.price().signum() > 0) byDay.put(p.date(), p.price());
        List<Point> out = new ArrayList<>();
        for (var e : byDay.entrySet()) {
            BigDecimal price = e.getValue();
            for (Adjustment a : adjustments) if (e.getKey().isBefore(a.exDate())) price = price.divide(a.factor(), 8, RoundingMode.HALF_EVEN);
            out.add(new Point(e.getKey(), price));
        }
        return out;
    }

    /** A day-on-day move this large with no recorded split or bonus is almost certainly an unrecorded corporate action. */
    static final double JUMP = 0.35;

    public static Metrics metrics(List<Point> series, List<Point> benchmark, LocalDate today) {
        if (series.size() < 2) return new Metrics(null, null, series.size(), null, null, null, null, null, null, null, null, false, "Not enough price history yet.");
        boolean reliable = true;
        for (int k = 1; k < series.size(); k++) {
            double r = ratio(series.get(k).price(), series.get(k - 1).price()) - 1;
            if (Math.abs(r) > JUMP) { reliable = false; break; }
        }
        LocalDate last = series.getLast().date();
        BigDecimal r1 = periodReturn(series, last.minusYears(1));
        BigDecimal c3 = null;
        Point p3 = at(series, last.minusYears(3), 10);
        if (p3 != null) c3 = pct(Math.pow(ratio(series.getLast().price(), p3.price()), 1.0 / 3.0) - 1);

        double[] weekly = weeklyReturns(series, last, 52);
        BigDecimal vol = weekly.length >= 20 ? pct(stdev(weekly) * Math.sqrt(52)) : null;

        // Largest fall from a peak within the last year.
        double peak = 0, worst = 0; LocalDate peakDate = null, troughDate = null, curPeakDate = null;
        for (Point p : series) {
            if (p.date().isBefore(last.minusYears(1))) continue;
            double v = p.price().doubleValue();
            if (v > peak) { peak = v; curPeakDate = p.date(); }
            double dd = v / peak - 1;
            if (dd < worst) { worst = dd; peakDate = curPeakDate; troughDate = p.date(); }
        }

        List<Double> rolling = new ArrayList<>();
        for (int w = 0; w < 52 * 2; w++) {
            LocalDate end = last.minusWeeks(w);
            Point e = at(series, end, 7), s = at(series, end.minusYears(1), 7);
            if (e == null || s == null) break;
            rolling.add(ratio(e.price(), s.price()) - 1);
        }
        Rolling roll = null;
        if (rolling.size() >= 4) {
            List<Double> sorted = rolling.stream().sorted().toList();
            double median = sorted.size() % 2 == 1 ? sorted.get(sorted.size() / 2) : (sorted.get(sorted.size() / 2 - 1) + sorted.get(sorted.size() / 2)) / 2;
            long positive = rolling.stream().filter(x -> x > 0).count();
            roll = new Rolling(rolling.size(), pct(sorted.getFirst()), pct(median), pct(sorted.getLast()),
                    BigDecimal.valueOf(100.0 * positive / rolling.size()).setScale(0, RoundingMode.HALF_EVEN));
        }

        BigDecimal beta = null;
        if (benchmark != null && benchmark.size() > 2) {
            double[] b = weeklyReturns(benchmark, last, 52);
            int n = Math.min(b.length, weekly.length);
            if (n >= 20) {
                double[] x = Arrays.copyOf(weekly, n), y = Arrays.copyOf(b, n);
                double my = mean(y), mx = mean(x), cov = 0, var = 0;
                for (int k = 0; k < n; k++) { cov += (x[k] - mx) * (y[k] - my); var += (y[k] - my) * (y[k] - my); }
                if (var > 0) beta = BigDecimal.valueOf(cov / var).setScale(2, RoundingMode.HALF_EVEN);
            }
        }
        String note = reliable ? (r1 == null ? "Less than a year of prices: 1-year figures are not available yet." : null)
                : "The prices jump by more than 35% in a day without a split or bonus on record; figures are left out until the corporate action is recorded.";
        if (!reliable) return new Metrics(series.getFirst().date(), last, series.size(), null, null, null, null, null, null, null, null, false, note);
        return new Metrics(series.getFirst().date(), last, series.size(), r1, c3, vol, worst < 0 ? pct(worst) : BigDecimal.ZERO.setScale(2),
                peakDate, troughDate, roll, beta, true, note);
    }

    static BigDecimal periodReturn(List<Point> s, LocalDate from) {
        Point start = at(s, from, 10);
        return start == null ? null : pct(ratio(s.getLast().price(), start.price()) - 1);
    }

    /** The last price on or before {@code d}, if it is no more than {@code tolerance} days earlier. */
    static Point at(List<Point> s, LocalDate d, int toleranceDays) {
        Point best = null;
        for (Point p : s) { if (p.date().isAfter(d)) break; best = p; }
        return best != null && !best.date().isBefore(d.minusDays(toleranceDays)) ? best : null;
    }

    static double[] weeklyReturns(List<Point> s, LocalDate last, int weeks) {
        List<Double> out = new ArrayList<>();
        for (int w = 0; w < weeks; w++) {
            Point e = at(s, last.minusWeeks(w), 6), b = at(s, last.minusWeeks(w + 1), 6);
            if (e == null || b == null) break;
            out.add(ratio(e.price(), b.price()) - 1);
        }
        return out.stream().mapToDouble(Double::doubleValue).toArray();
    }

    private static double ratio(BigDecimal a, BigDecimal b) { return a.doubleValue() / b.doubleValue(); }
    private static double mean(double[] x) { return Arrays.stream(x).average().orElse(0); }
    private static double stdev(double[] x) {
        double m = mean(x), s = 0;
        for (double v : x) s += (v - m) * (v - m);
        return Math.sqrt(s / (x.length - 1));
    }
    private static BigDecimal pct(double fraction) { return BigDecimal.valueOf(fraction * 100).setScale(2, RoundingMode.HALF_EVEN); }
}
