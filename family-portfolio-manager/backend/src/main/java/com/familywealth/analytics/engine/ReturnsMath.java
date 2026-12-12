package com.familywealth.analytics.engine;

import com.familywealth.transaction.domain.Leg;
import com.familywealth.transaction.domain.TransactionType;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.Predicate;

/**
 * Investor cash flows from ledger movements, and a benchmark comparison on the same flows. Pure:
 * no database, so every rule is unit-tested.
 * <ul>
 *   <li>Purchases, fees and taxes are money in (negative); sale proceeds and income are money out
 *       (positive). Reinvested income, splits, bonuses and cash deposits/withdrawals are not flows.</li>
 *   <li>A transfer, merger or demerger whose other side is inside the scope moves nothing in or out.
 *       When the other side is outside (e.g. one member's view of a gift to another), the holding
 *       enters or leaves at the cost it carries.</li>
 * </ul>
 */
public final class ReturnsMath {
    private ReturnsMath() {}

    /**
     * One ledger transaction, in base currency. {@code carriedCostBase}: for linked legs, the cost
     * the movement carried (null otherwise). {@code counterpartMemberIds}: members on the other side
     * of a linked movement (empty when it comes from or goes to outside the family).
     */
    public record Movement(long id, Long memberId, Long instrumentId, TransactionType type, Leg leg, LocalDate date,
                           BigDecimal netBase, BigDecimal carriedCostBase, Set<Long> counterpartMemberIds) {}

    /** Flows for the movements; {@code inside} says whether a member belongs to the scope. Same-day flows are summed. */
    public static List<CashFlow> flows(Collection<Movement> movements, Predicate<Long> inside) {
        TreeMap<LocalDate, BigDecimal> byDay = new TreeMap<>();
        for (Movement m : movements) {
            BigDecimal f = flow(m, inside);
            if (f != null && f.signum() != 0) byDay.merge(m.date(), f, BigDecimal::add);
        }
        List<CashFlow> out = new ArrayList<>();
        byDay.forEach((d, a) -> { if (a.signum() != 0) out.add(new CashFlow(d, a)); });
        return out;
    }

    static BigDecimal flow(Movement m, Predicate<Long> inside) {
        return switch (m.type().effect()) {
            case ACQUIRE, EXPENSE -> m.netBase().negate();
            case DISPOSE, DISPOSE_ALL, INCOME -> m.netBase();
            case INCOME_REINVEST, SPLIT, BONUS, CASH, ADJUSTMENT -> null;
            case LINKED_MOVE -> {
                boolean internal = !m.counterpartMemberIds().isEmpty() && m.counterpartMemberIds().stream().allMatch(inside);
                if (internal) yield null;
                if (m.leg() == Leg.IN) {
                    // from outside the family with a stated cost, or from a member outside the scope at carried cost
                    BigDecimal cost = m.carriedCostBase() != null ? m.carriedCostBase() : m.netBase();
                    yield cost == null ? null : cost.negate();
                }
                yield m.carriedCostBase();
            }
        };
    }

    public static BigDecimal moneyIn(List<CashFlow> flows) {
        return flows.stream().map(CashFlow::amount).filter(a -> a.signum() < 0).reduce(BigDecimal.ZERO, BigDecimal::add).negate();
    }

    public static BigDecimal moneyOut(List<CashFlow> flows) {
        return flows.stream().map(CashFlow::amount).filter(a -> a.signum() > 0).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** Benchmark outcome: what the same money would be worth in the benchmark today, and its XIRR. */
    public record BenchmarkOutcome(BigDecimal valueToday, XirrResult xirr, String reason) {
        public static BenchmarkOutcome unavailable(String reason) {
            return new BenchmarkOutcome(null, XirrResult.unavailable(reason), reason);
        }
    }

    public static final int MAX_PRICE_GAP_DAYS = 10;

    /**
     * Public-market equivalent: every rupee invested buys benchmark units at that day's price, every
     * rupee taken out sells them. Needs a benchmark price within {@link #MAX_PRICE_GAP_DAYS} of each flow.
     */
    public static BenchmarkOutcome benchmark(List<CashFlow> flows, NavigableMap<LocalDate, BigDecimal> prices, LocalDate asOf,
                                             XirrCalculator xirr) {
        if (flows.isEmpty()) return BenchmarkOutcome.unavailable("No investments in this period");
        BigDecimal units = BigDecimal.ZERO;
        MathContext mc = MathContext.DECIMAL64;
        for (CashFlow f : flows) {
            BigDecimal p = priceOn(prices, f.date());
            if (p == null) return BenchmarkOutcome.unavailable("No benchmark price near " + f.date() + " (load price history)");
            units = units.subtract(f.amount().divide(p, mc), mc);
        }
        if (units.signum() < 0) {
            return BenchmarkOutcome.unavailable("More was taken out than the benchmark investment would have been worth at the time");
        }
        BigDecimal last = priceOn(prices, asOf);
        if (last == null) return BenchmarkOutcome.unavailable("No recent benchmark price (refresh prices)");
        BigDecimal value = units.multiply(last, mc).setScale(2, RoundingMode.HALF_EVEN);
        List<CashFlow> all = new ArrayList<>(flows);
        all.add(new CashFlow(asOf, value));
        return new BenchmarkOutcome(value, xirr.calculate(all), null);
    }

    private static BigDecimal priceOn(NavigableMap<LocalDate, BigDecimal> prices, LocalDate d) {
        Map.Entry<LocalDate, BigDecimal> e = prices.floorEntry(d);
        if (e == null || ChronoUnit.DAYS.between(e.getKey(), d) > MAX_PRICE_GAP_DAYS) return null;
        return e.getValue();
    }
}
