package com.familywealth.sip;

import com.familywealth.sip.SipPlan.Frequency;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.*;

/**
 * SIP schedule maths, kept pure for testing: due dates (with optional yearly step-up), matching due
 * instalments to actual ledger purchases, and spotting SIPs in purchase history.
 */
public final class SipSchedule {
    private SipSchedule() {}

    /** Purchases are matched to a due date from this many days before it ... */
    public static final int MATCH_DAYS_BEFORE = 5;
    /** ... to this many days after (allotment delays, holidays). Also the grace period before "missed". */
    public static final int MATCH_DAYS_AFTER = 10;
    private static final BigDecimal AMOUNT_TOLERANCE = new BigDecimal("0.02");
    private static final BigDecimal MIN_TOLERANCE = new BigDecimal("10");

    public record Plan(Frequency frequency, Integer dayOfMonth, Integer dayOfWeek, LocalDate start, LocalDate end,
                       BigDecimal amount, BigDecimal stepUpPct) {}

    public record Due(LocalDate date, BigDecimal amount) {}

    public record Purchase(long transactionId, LocalDate date, BigDecimal amount) {}

    public record Pause(LocalDate from, LocalDate until) {
        boolean covers(LocalDate d) { return !d.isBefore(from) && (until == null || d.isBefore(until)); }
    }

    public enum InstalmentStatus { PAID, DUE, MISSED, SKIPPED, UPCOMING }

    public record Instalment(LocalDate dueDate, BigDecimal expectedAmount, InstalmentStatus status,
                             Long transactionId, LocalDate paidOn, BigDecimal paidAmount) {}

    /** Due dates from the start up to {@code upTo} (inclusive) and the end date. */
    public static List<Due> dues(Plan p, LocalDate upTo) {
        List<Due> out = new ArrayList<>();
        LocalDate last = p.end() != null && p.end().isBefore(upTo) ? p.end() : upTo;
        LocalDate d = first(p);
        while (!d.isAfter(last)) {
            out.add(new Due(d, amountOn(p, d)));
            d = next(p, d);
        }
        return out;
    }

    /** The next {@code count} due dates strictly after {@code after}. */
    public static List<Due> upcoming(Plan p, LocalDate after, int count) {
        List<Due> out = new ArrayList<>();
        LocalDate d = first(p);
        while (!d.isAfter(after)) d = next(p, d);
        while (out.size() < count && (p.end() == null || !d.isAfter(p.end()))) {
            out.add(new Due(d, amountOn(p, d)));
            d = next(p, d);
        }
        return out;
    }

    static LocalDate first(Plan p) {
        if (p.frequency() == Frequency.WEEKLY) {
            return p.start().with(TemporalAdjusters.nextOrSame(DayOfWeek.of(p.dayOfWeek())));
        }
        LocalDate d = p.start().withDayOfMonth(p.dayOfMonth());
        return d.isBefore(p.start()) ? d.plusMonths(1) : d;
    }

    static LocalDate next(Plan p, LocalDate d) {
        return switch (p.frequency()) {
            case WEEKLY -> d.plusWeeks(1);
            case MONTHLY -> d.plusMonths(1).withDayOfMonth(p.dayOfMonth());
            case QUARTERLY -> d.plusMonths(3).withDayOfMonth(p.dayOfMonth());
        };
    }

    /** Amount with the yearly step-up applied for each full year since the start, to the rupee. */
    public static BigDecimal amountOn(Plan p, LocalDate d) {
        if (p.stepUpPct() == null || p.stepUpPct().signum() == 0) return p.amount();
        long years = ChronoUnit.YEARS.between(p.start(), d);
        BigDecimal factor = BigDecimal.ONE.add(p.stepUpPct().movePointLeft(2)).pow((int) years, MathContext.DECIMAL64);
        return p.amount().multiply(factor).setScale(0, RoundingMode.HALF_UP);
    }

    /**
     * Matches each due instalment to the closest unused purchase within the window whose amount is
     * within 2% (or ₹10). Purchases are used once; unmatched ones are extra investments.
     */
    public static List<Instalment> match(List<Due> dues, List<Purchase> purchases, List<Pause> pauses, LocalDate today) {
        Set<Long> used = new HashSet<>();
        List<Instalment> out = new ArrayList<>();
        for (Due due : dues) {
            BigDecimal tol = due.amount().multiply(AMOUNT_TOLERANCE).max(MIN_TOLERANCE);
            Purchase best = null;
            long bestGap = Long.MAX_VALUE;
            for (Purchase p : purchases) {
                if (used.contains(p.transactionId())) continue;
                if (p.date().isBefore(due.date().minusDays(MATCH_DAYS_BEFORE)) || p.date().isAfter(due.date().plusDays(MATCH_DAYS_AFTER))) continue;
                if (p.amount().subtract(due.amount()).abs().compareTo(tol) > 0) continue;
                long gap = Math.abs(ChronoUnit.DAYS.between(due.date(), p.date()));
                if (gap < bestGap) { best = p; bestGap = gap; }
            }
            if (best != null) {
                used.add(best.transactionId());
                out.add(new Instalment(due.date(), due.amount(), InstalmentStatus.PAID, best.transactionId(), best.date(), best.amount()));
            } else {
                InstalmentStatus s = pauses.stream().anyMatch(pz -> pz.covers(due.date())) ? InstalmentStatus.SKIPPED
                        : due.date().isAfter(today) ? InstalmentStatus.UPCOMING
                        : due.date().plusDays(MATCH_DAYS_AFTER).isBefore(today) ? InstalmentStatus.MISSED : InstalmentStatus.DUE;
                out.add(new Instalment(due.date(), due.amount(), s, null, null, null));
            }
        }
        return out;
    }

    /** A recurring pattern found in purchase history. */
    public record Detected(int dayOfMonth, BigDecimal amount, LocalDate start, LocalDate lastPurchase, int purchases) {}

    /**
     * Finds a monthly pattern: at least 3 purchases in consecutive months, amounts within 5% of their
     * median and on similar days of the month. Returns the longest such run, if any.
     */
    public static Optional<Detected> detectMonthly(List<Purchase> purchases) {
        List<Purchase> sorted = purchases.stream().sorted(Comparator.comparing(Purchase::date)).toList();
        List<Purchase> best = List.of(), run = new ArrayList<>();
        for (Purchase p : sorted) {
            if (!run.isEmpty()) {
                Purchase prev = run.getLast();
                long months = ChronoUnit.MONTHS.between(prev.date().withDayOfMonth(1), p.date().withDayOfMonth(1));
                boolean similar = p.amount().subtract(prev.amount()).abs().compareTo(prev.amount().multiply(new BigDecimal("0.05"))) <= 0;
                boolean dayClose = Math.abs(p.date().getDayOfMonth() - prev.date().getDayOfMonth()) <= 7;
                if (months == 0) continue;                                   // second purchase in a month: not part of the pattern
                if (months != 1 || !similar || !dayClose) {
                    if (run.size() > best.size()) best = List.copyOf(run);
                    run = new ArrayList<>();
                }
            }
            run.add(p);
        }
        if (run.size() > best.size()) best = List.copyOf(run);
        if (best.size() < 3) return Optional.empty();
        List<BigDecimal> amounts = best.stream().map(Purchase::amount).sorted().toList();
        BigDecimal median = amounts.get(amounts.size() / 2);
        Map<Integer, Long> days = new HashMap<>();
        best.forEach(p -> days.merge(Math.min(p.date().getDayOfMonth(), 28), 1L, Long::sum));
        int day = days.entrySet().stream().max(Map.Entry.<Integer, Long>comparingByValue().thenComparing(Map.Entry.comparingByKey(Comparator.reverseOrder())))
                .orElseThrow().getKey();
        return Optional.of(new Detected(day, median.setScale(0, RoundingMode.HALF_UP), best.getFirst().date(), best.getLast().date(), best.size()));
    }
}
