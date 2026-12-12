package com.familywealth.networth;

import com.familywealth.networth.NetWorthItem.Compounding;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;

/** Pure valuation rules for net-worth items, kept separate so they can be unit-tested. */
public final class NetWorthMath {
    private NetWorthMath() {}

    /** Entered values older than this are flagged as stale (they are still used, never replaced). */
    public static final int STALE_DAYS = 180;
    private static final BigDecimal DAYS_IN_YEAR = BigDecimal.valueOf(365);
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    public record Terms(BigDecimal principal, BigDecimal ratePct, LocalDate start, LocalDate maturity, Compounding compounding) {}

    public record Entry(LocalDate asOf, BigDecimal amount, String source) {}

    public enum State { VALUED, MATURED, CLOSED, NOT_VALUED, NOT_STARTED }

    /** {@code amount} is the whole item's value; null when there is nothing to value it with. */
    public record Valuation(State state, BigDecimal amount, LocalDate asOf, String source, boolean stale) {}

    /**
     * Value on {@code date}. A closed item is worth nothing from its closing date. Deposits with terms are
     * calculated (interest accrues to maturity, then stops). Otherwise the latest entered value on or before
     * the date is used; with none, the item is NOT_VALUED and must be left out of totals, not counted as zero.
     */
    public static Valuation valueOn(Terms terms, LocalDate closedOn, List<Entry> entriesAscending, LocalDate date) {
        if (closedOn != null && !date.isBefore(closedOn)) return new Valuation(State.CLOSED, BigDecimal.ZERO, closedOn, "CLOSED", false);
        if (terms != null) {
            if (date.isBefore(terms.start())) return new Valuation(State.NOT_STARTED, BigDecimal.ZERO, date, "CALCULATED", false);
            boolean matured = terms.maturity() != null && date.isAfter(terms.maturity());
            LocalDate end = matured ? terms.maturity() : date;
            return new Valuation(matured ? State.MATURED : State.VALUED, depositValue(terms, end), end, "CALCULATED", false);
        }
        Entry latest = null;
        for (Entry e : entriesAscending) {
            if (e.asOf().isAfter(date)) break;
            latest = e;
        }
        if (latest == null) return new Valuation(State.NOT_VALUED, null, null, null, false);
        boolean stale = ChronoUnit.DAYS.between(latest.asOf(), date) > STALE_DAYS;
        return new Valuation(State.VALUED, latest.amount(), latest.asOf(), latest.source(), stale);
    }

    /**
     * Deposit value on {@code end}: interest compounds on each completed period; the part-period since the
     * last compounding date earns simple interest (how Indian banks accrue FDs). Rounded to the paisa.
     */
    public static BigDecimal depositValue(Terms t, LocalDate end) {
        BigDecimal rate = t.ratePct().divide(HUNDRED, MathContext.DECIMAL64);
        if (t.compounding() == Compounding.SIMPLE) {
            BigDecimal years = BigDecimal.valueOf(ChronoUnit.DAYS.between(t.start(), end)).divide(DAYS_IN_YEAR, MathContext.DECIMAL64);
            return t.principal().multiply(BigDecimal.ONE.add(rate.multiply(years))).setScale(2, RoundingMode.HALF_UP);
        }
        int monthsPerPeriod = switch (t.compounding()) {
            case MONTHLY -> 1;
            case QUARTERLY -> 3;
            case HALF_YEARLY -> 6;
            default -> 12;
        };
        int perYear = 12 / monthsPerPeriod;
        int periods = (int) (ChronoUnit.MONTHS.between(t.start(), end) / monthsPerPeriod);
        LocalDate lastCompounding = t.start().plusMonths((long) periods * monthsPerPeriod);
        BigDecimal compounded = t.principal().multiply(BigDecimal.ONE.add(rate.divide(BigDecimal.valueOf(perYear), MathContext.DECIMAL64))
                .pow(periods, MathContext.DECIMAL64));
        BigDecimal partYears = BigDecimal.valueOf(ChronoUnit.DAYS.between(lastCompounding, end)).divide(DAYS_IN_YEAR, MathContext.DECIMAL64);
        return compounded.multiply(BigDecimal.ONE.add(rate.multiply(partYears))).setScale(2, RoundingMode.HALF_UP);
    }

    /** The family's share of an item held jointly with someone outside it. */
    public static BigDecimal share(BigDecimal amount, BigDecimal ownershipPct) {
        if (amount == null) return null;
        return amount.multiply(ownershipPct).divide(HUNDRED, 2, RoundingMode.HALF_UP);
    }
}
