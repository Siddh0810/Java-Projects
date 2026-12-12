package com.familywealth.watchlist;

import com.familywealth.watchlist.PriceAlert.Kind;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.Period;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Pure watchlist rules: price changes over periods and when an alert fires. */
public final class WatchlistMath {
    private WatchlistMath() {}

    /** A previous price older than this (holidays included) is too far back to call a "day" move. */
    static final int MAX_GAP_DAYS = 10;
    /** A period return needs a price within this many days before the period start. */
    static final int PERIOD_TOLERANCE_DAYS = 7;
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    public record PricePoint(LocalDate date, BigDecimal price) {}

    public record Change(LocalDate fromDate, BigDecimal fromPrice, BigDecimal amount, BigDecimal pct) {}

    public static final Map<String, Period> PERIODS = periods();

    private static Map<String, Period> periods() {
        Map<String, Period> m = new LinkedHashMap<>();
        m.put("1W", Period.ofWeeks(1));
        m.put("1M", Period.ofMonths(1));
        m.put("3M", Period.ofMonths(3));
        m.put("6M", Period.ofMonths(6));
        m.put("1Y", Period.ofYears(1));
        return m;
    }

    /** Change from the previous price to the latest one, if the previous price is recent enough. */
    public static Optional<Change> dayChange(List<PricePoint> ascending) {
        if (ascending.size() < 2) return Optional.empty();
        PricePoint last = ascending.getLast(), prev = ascending.get(ascending.size() - 2);
        if (ChronoUnit.DAYS.between(prev.date(), last.date()) > MAX_GAP_DAYS) return Optional.empty();
        return Optional.of(change(prev, last));
    }

    /**
     * Change over each period, measured from the last price on or before (latest date − period). Empty
     * for a period when history does not go back that far (it is not assumed to be zero).
     */
    public static Map<String, BigDecimal> returns(List<PricePoint> ascending) {
        Map<String, BigDecimal> out = new LinkedHashMap<>();
        if (ascending.isEmpty()) return out;
        PricePoint last = ascending.getLast();
        for (var e : PERIODS.entrySet()) {
            LocalDate target = last.date().minus(e.getValue());
            PricePoint base = null;
            for (PricePoint p : ascending) {
                if (p.date().isAfter(target)) break;
                base = p;
            }
            if (base != null && ChronoUnit.DAYS.between(base.date(), target) <= PERIOD_TOLERANCE_DAYS) out.put(e.getKey(), change(base, last).pct());
        }
        return out;
    }

    public static Change change(PricePoint from, PricePoint to) {
        BigDecimal amount = to.price().subtract(from.price());
        BigDecimal pct = from.price().signum() == 0 ? null : amount.multiply(HUNDRED).divide(from.price(), MathContext.DECIMAL64).setScale(2, RoundingMode.HALF_UP);
        return new Change(from.date(), from.price(), amount, pct);
    }

    public record Trigger(BigDecimal price, LocalDate priceDate, BigDecimal movePct, String message) {}

    /**
     * Whether an alert fires on the latest price. Only a fresh price can fire an alert; a day-move alert
     * fires at most once per price date.
     */
    public static Optional<Trigger> evaluate(Kind kind, BigDecimal threshold, PricePoint latest, boolean fresh,
                                             Optional<Change> day, LocalDate lastTriggeredPriceDate) {
        if (latest == null || !fresh) return Optional.empty();
        BigDecimal price = latest.price();
        switch (kind) {
            case PRICE_ABOVE -> {
                if (price.compareTo(threshold) >= 0) return Optional.of(new Trigger(price, latest.date(), null,
                        "is at " + plain(price) + ", at or above your target of " + plain(threshold)));
            }
            case PRICE_BELOW -> {
                if (price.compareTo(threshold) <= 0) return Optional.of(new Trigger(price, latest.date(), null,
                        "is at " + plain(price) + ", at or below your target of " + plain(threshold)));
            }
            default -> {
                if (day.isEmpty() || day.get().pct() == null || latest.date().equals(lastTriggeredPriceDate)) return Optional.empty();
                BigDecimal pct = day.get().pct();
                boolean fires = switch (kind) {
                    case DAY_MOVE_UP -> pct.compareTo(threshold) >= 0;
                    case DAY_MOVE_DOWN -> pct.negate().compareTo(threshold) >= 0;
                    default -> pct.abs().compareTo(threshold) >= 0;
                };
                if (fires) return Optional.of(new Trigger(price, latest.date(), pct,
                        (pct.signum() >= 0 ? "rose " : "fell ") + pct.abs().toPlainString() + "% to " + plain(price)
                                + " (alert at " + threshold.stripTrailingZeros().toPlainString() + "%)"));
            }
        }
        return Optional.empty();
    }

    private static String plain(BigDecimal v) {
        return v.setScale(Math.min(Math.max(v.stripTrailingZeros().scale(), 2), 4), RoundingMode.HALF_UP).toPlainString();
    }
}
