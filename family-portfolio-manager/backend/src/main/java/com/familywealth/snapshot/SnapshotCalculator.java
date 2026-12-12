package com.familywealth.snapshot;

import com.familywealth.common.money.FinancialMath;
import com.familywealth.holdings.engine.PositionState;
import com.familywealth.marketdata.DataQuality;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * Values a family member's portfolio on given days from position states, stored prices and exchange
 * rates. Pure: no database access, so the valuation rules are unit-tested directly.
 * <ul>
 *   <li>Quantity, cost and cumulative realized P&amp;L/income/charges come from the position's state after
 *       its last transaction on or before the day.</li>
 *   <li>The price is the latest stored one on or before the day. Older than the staleness limit →
 *       used but counted as stale; older than {@link #MAX_PRICE_AGE_DAYS} → not used (the position is
 *       counted as unpriced). A position is never valued at zero.</li>
 *   <li>Foreign-currency positions need an exchange rate at most {@link #MAX_FX_AGE_DAYS} old.</li>
 * </ul>
 */
public final class SnapshotCalculator {
    public static final int MAX_PRICE_AGE_DAYS = 90;
    public static final int MAX_FX_AGE_DAYS = 10;
    private static final int MANUAL_STALE_DAYS = 31;

    public record PricePoint(BigDecimal price, DataQuality quality) {}

    /** One holding of one member: its currency and its state after each transaction date. */
    public record Position(Long memberId, Long instrumentId, String currency, NavigableMap<LocalDate, PositionState> states) {}

    public record DayValue(Long memberId, LocalDate date, BigDecimal investedBase, BigDecimal pricedCostBase, BigDecimal marketValueBase,
                           BigDecimal realizedPnlBase, BigDecimal incomeBase, BigDecimal expensedBase,
                           int openPositions, int unpricedPositions, int stalePositions) {
        public BigDecimal unrealizedPnlBase() { return marketValueBase.subtract(pricedCostBase); }

        /** Unrealized (priced positions) + realized + income − expensed charges. */
        public BigDecimal totalPnlBase() { return unrealizedPnlBase().add(realizedPnlBase).add(incomeBase).subtract(expensedBase); }

        public boolean complete() { return unpricedPositions == 0; }
    }

    private final String baseCurrency;
    private final int staleAfterDays;

    public SnapshotCalculator(String baseCurrency, int staleAfterDays) {
        this.baseCurrency = baseCurrency;
        this.staleAfterDays = staleAfterDays;
    }

    public List<DayValue> values(Long memberId, List<LocalDate> days, List<Position> positions,
                                 Map<Long, NavigableMap<LocalDate, PricePoint>> prices,
                                 Map<String, NavigableMap<LocalDate, BigDecimal>> fx,
                                 List<AccountLevelEntry> accountLevel) {
        List<AccountLevelEntry> own = accountLevel.stream().filter(a -> a.memberId().equals(memberId))
                .sorted(Comparator.comparing(AccountLevelEntry::date)).toList();
        List<DayValue> out = new ArrayList<>(days.size());
        for (LocalDate day : days) {
            BigDecimal invested = BigDecimal.ZERO, pricedCost = BigDecimal.ZERO, mv = BigDecimal.ZERO;
            BigDecimal realized = BigDecimal.ZERO, income = BigDecimal.ZERO, expensed = BigDecimal.ZERO;
            int open = 0, unpriced = 0, stale = 0;
            for (Position p : positions) {
                if (!p.memberId().equals(memberId)) continue;
                Map.Entry<LocalDate, PositionState> e = p.states().floorEntry(day);
                if (e == null) continue;
                PositionState s = e.getValue();
                realized = realized.add(s.realizedPnlBase());
                income = income.add(s.incomeBase());
                expensed = expensed.add(s.expensedChargesBase());
                BigDecimal qty = s.quantity();
                if (qty.signum() <= 0) continue;
                open++;
                BigDecimal cost = s.costBasisBase();
                invested = invested.add(cost);

                Map.Entry<LocalDate, PricePoint> pe = prices.getOrDefault(p.instrumentId(), Collections.emptyNavigableMap()).floorEntry(day);
                long age = pe == null ? Long.MAX_VALUE : ChronoUnit.DAYS.between(pe.getKey(), day);
                BigDecimal rate = rate(p.currency(), day, fx);
                if (pe == null || age > MAX_PRICE_AGE_DAYS || rate == null) {
                    unpriced++;
                    continue;
                }
                boolean manual = pe.getValue().quality() == DataQuality.MANUAL;
                if (age > (manual ? MANUAL_STALE_DAYS : staleAfterDays) || pe.getValue().quality() == DataQuality.STALE) stale++;
                mv = mv.add(qty.multiply(pe.getValue().price()).multiply(rate));
                pricedCost = pricedCost.add(cost);
            }
            for (AccountLevelEntry a : own) {
                if (a.date().isAfter(day)) break;
                income = income.add(a.incomeBase());
                expensed = expensed.add(a.expenseBase());
            }
            out.add(new DayValue(memberId, day, m(invested), m(pricedCost), m(mv), m(realized), m(income), m(expensed), open, unpriced, stale));
        }
        return out;
    }

    private BigDecimal rate(String currency, LocalDate day, Map<String, NavigableMap<LocalDate, BigDecimal>> fx) {
        if (baseCurrency.equals(currency)) return BigDecimal.ONE;
        Map.Entry<LocalDate, BigDecimal> e = fx.getOrDefault(currency, Collections.emptyNavigableMap()).floorEntry(day);
        if (e == null || ChronoUnit.DAYS.between(e.getKey(), day) > MAX_FX_AGE_DAYS) return null;
        return e.getValue();
    }

    private static BigDecimal m(BigDecimal v) { return FinancialMath.money(v); }

    /** Monday–Friday dates from {@code from} to {@code to} inclusive. */
    public static List<LocalDate> weekdays(LocalDate from, LocalDate to) {
        List<LocalDate> out = new ArrayList<>();
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
            if (d.getDayOfWeek() != DayOfWeek.SATURDAY && d.getDayOfWeek() != DayOfWeek.SUNDAY) out.add(d);
        }
        return out;
    }

    /** The latest weekday on or before {@code d}. */
    public static LocalDate weekdayOnOrBefore(LocalDate d) {
        while (d.getDayOfWeek() == DayOfWeek.SATURDAY || d.getDayOfWeek() == DayOfWeek.SUNDAY) d = d.minusDays(1);
        return d;
    }
}
