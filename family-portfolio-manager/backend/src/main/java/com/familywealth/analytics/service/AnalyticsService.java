package com.familywealth.analytics.service;

import com.familywealth.analytics.engine.CashFlow;
import com.familywealth.analytics.engine.ReturnsMath;
import com.familywealth.analytics.engine.ReturnsMath.Movement;
import com.familywealth.analytics.engine.XirrCalculator;
import com.familywealth.analytics.engine.XirrResult;
import com.familywealth.common.money.FinancialMath;
import com.familywealth.family.entity.FamilyMember;
import com.familywealth.family.repository.FamilyMemberRepository;
import com.familywealth.holdings.dto.PortfolioDtos.HoldingView;
import com.familywealth.holdings.engine.CarriedLot;
import com.familywealth.holdings.service.HoldingsCalculationService;
import com.familywealth.holdings.service.PortfolioValuationService;
import com.familywealth.holdings.service.PositionKey;
import com.familywealth.marketdata.DataQuality;
import com.familywealth.marketdata.MarketPrice;
import com.familywealth.marketdata.MarketPriceRepository;
import com.familywealth.transaction.domain.Leg;
import com.familywealth.transaction.domain.TransactionEffect;
import com.familywealth.transaction.entity.LedgerTransaction;
import com.familywealth.transaction.repository.LedgerTransactionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Money-weighted returns (XIRR) from the ledger's actual cash flows, for a scope of family members,
 * each member and each holding, plus a comparison with benchmark indices on the same cash flows.
 * A return is reported as unavailable, with the reason, whenever it cannot be computed honestly
 * (e.g. a holding has no price); it is never shown as 0%.
 */
@Service
public class AnalyticsService {
    private final LedgerTransactionRepository ledger;
    private final HoldingsCalculationService calculation;
    private final PortfolioValuationService valuation;
    private final MarketPriceRepository prices;
    private final FamilyMemberRepository members;
    private final BenchmarkService benchmarks;
    private final XirrCalculator xirr = new XirrCalculator();

    public AnalyticsService(LedgerTransactionRepository ledger, HoldingsCalculationService calculation, PortfolioValuationService valuation,
                            MarketPriceRepository prices, FamilyMemberRepository members, BenchmarkService benchmarks) {
        this.ledger = ledger;
        this.calculation = calculation;
        this.valuation = valuation;
        this.prices = prices;
        this.members = members;
        this.benchmarks = benchmarks;
    }

    public record BenchmarkView(String symbol, String name, BigDecimal valueToday, BigDecimal xirr, String reason) {}

    public record MemberReturns(Long memberId, String name, BigDecimal moneyIn, BigDecimal moneyOut, BigDecimal currentValue,
                                BigDecimal gain, BigDecimal xirr, String reason) {}

    public record HoldingReturns(Long holdingId, Long memberId, String memberName, String accountName, Long instrumentId, String instrumentName,
                                 String symbol, String assetType, boolean open, LocalDate since, long days, BigDecimal moneyIn, BigDecimal moneyOut,
                                 BigDecimal currentValue, BigDecimal gain, BigDecimal absoluteReturnPct, BigDecimal xirr, String reason) {}

    public record Returns(LocalDate asOf, LocalDate since, BigDecimal moneyIn, BigDecimal moneyOut, BigDecimal currentValue, BigDecimal gain,
                          BigDecimal xirr, String reason, int unpricedHoldings, List<BenchmarkView> benchmarks,
                          List<MemberReturns> byMember, List<HoldingReturns> holdings, List<String> notes) {}

    /** {@code scope} must already be access-checked. With {@code detail}, includes per-member and per-holding returns. */
    @Transactional(readOnly = true)
    public Returns returns(Set<Long> scope, boolean detail) {
        LocalDate asOf = LocalDate.now();
        List<LedgerTransaction> txns = scope.isEmpty() ? List.of() : ledger.findActiveByMembers(scope);
        Map<Long, Movement> movements = movements(txns);
        List<HoldingView> all = valuation.holdings(new PortfolioValuationService.Scope(scope, null, null, true));

        List<CashFlow> flows = ReturnsMath.flows(movements.values(), scope::contains);
        Terminal t = terminal(all);
        XirrResult x = explain(withTerminal(flows, t, asOf), flows, t, asOf);
        List<String> notes = new ArrayList<>();
        notes.add("XIRR is the annual return on your money, considering when each rupee went in and came out (purchases, sales, "
                + "dividends and fees, plus today's value). Transfers between family members in this view are not flows.");

        List<BenchmarkView> bench = new ArrayList<>();
        for (BenchmarkService.Benchmark b : benchmarks.benchmarks()) {
            NavigableMap<LocalDate, BigDecimal> series = new TreeMap<>();
            for (MarketPrice p : prices.findHistory(List.of(b.instrument().getId()), asOf, DataQuality.INVALID)) series.put(p.getPriceDate(), p.getPrice());
            ReturnsMath.BenchmarkOutcome o = series.isEmpty()
                    ? ReturnsMath.BenchmarkOutcome.unavailable("No price history for " + b.symbol() + " yet (Admin → Market Data → Load history for all holdings)")
                    : ReturnsMath.benchmark(flows, series, asOf, xirr);
            bench.add(new BenchmarkView(b.symbol(), b.name(), o.valueToday(), pct(o.xirr()), o.reason() != null ? o.reason() : o.xirr().reason()));
        }

        List<MemberReturns> byMember = new ArrayList<>();
        List<HoldingReturns> byHolding = new ArrayList<>();
        if (detail) {
            Map<Long, String> names = members.findAllById(scope).stream().collect(Collectors.toMap(FamilyMember::getId, FamilyMember::getFullName));
            for (Long m : scope.stream().sorted().toList()) {
                List<Movement> mine = movements.values().stream().filter(v -> v.memberId().equals(m)).toList();
                if (mine.isEmpty()) continue;
                List<CashFlow> mf = ReturnsMath.flows(mine, id -> id.equals(m));
                Terminal mt = terminal(all.stream().filter(h -> h.familyMemberId().equals(m)).toList());
                XirrResult mx = explain(withTerminal(mf, mt, asOf), mf, mt, asOf);
                byMember.add(new MemberReturns(m, names.get(m), money(ReturnsMath.moneyIn(mf)), money(ReturnsMath.moneyOut(mf)), mt.value,
                        gain(mf, mt), pct(mx), mx.reason()));
            }
            Map<List<Long>, List<Movement>> byPosition = new LinkedHashMap<>();
            for (LedgerTransaction tr : txns) {
                if (tr.getInstrumentId() == null) continue;
                byPosition.computeIfAbsent(List.of(tr.getFamilyMemberId(), tr.getAccountId(), tr.getInstrumentId()), k -> new ArrayList<>()).add(movements.get(tr.getId()));
            }
            Map<List<Long>, HoldingView> views = all.stream().collect(Collectors.toMap(
                    h -> List.of(h.familyMemberId(), h.accountId(), h.instrumentId()), h -> h, (a, b) -> a));
            for (var e : byPosition.entrySet()) {
                HoldingView h = views.get(e.getKey());
                if (h == null) continue;
                List<CashFlow> hf = ReturnsMath.flows(e.getValue(), id -> false);
                if (hf.isEmpty()) continue;
                Terminal ht = terminal(List.of(h));
                XirrResult hx = explain(withTerminal(hf, ht, asOf), hf, ht, asOf);
                LocalDate since = hf.getFirst().date();
                BigDecimal in = ReturnsMath.moneyIn(hf);
                BigDecimal g = gain(hf, ht);
                byHolding.add(new HoldingReturns(h.holdingId(), h.familyMemberId(), h.memberName(), h.accountName(), h.instrumentId(), h.instrumentName(),
                        h.symbol(), h.assetType().name(), h.quantity().signum() != 0, since, ChronoUnit.DAYS.between(since, asOf), money(in),
                        money(ReturnsMath.moneyOut(hf)), ht.value, g,
                        g == null || in.signum() == 0 ? null : g.multiply(BigDecimal.valueOf(100)).divide(in, 2, RoundingMode.HALF_EVEN),
                        pct(hx), hx.reason()));
            }
            if (byHolding.stream().anyMatch(h -> h.days() < 365 && h.xirr() != null)) {
                notes.add("For holdings held under a year, XIRR annualises a short-term result and can look extreme; the absolute return is more telling.");
            }
        }
        return new Returns(asOf, flows.isEmpty() ? null : flows.getFirst().date(), money(ReturnsMath.moneyIn(flows)), money(ReturnsMath.moneyOut(flows)),
                t.value, gain(flows, t), pct(x), x.reason(), t.unpriced, bench, byMember, byHolding, notes);
    }

    /** Today's value of open holdings; null value (and a count) when any of them has no price. */
    private record Terminal(BigDecimal value, int unpriced, int open) {}

    private static Terminal terminal(List<HoldingView> holdings) {
        BigDecimal v = BigDecimal.ZERO;
        int unpriced = 0, open = 0;
        for (HoldingView h : holdings) {
            if (h.quantity().signum() == 0) continue;
            open++;
            if (h.marketValueBase() == null) unpriced++;
            else v = v.add(h.marketValueBase());
        }
        return new Terminal(unpriced > 0 ? null : FinancialMath.money(v), unpriced, open);
    }

    private XirrResult withTerminal(List<CashFlow> flows, Terminal t, LocalDate asOf) {
        if (t.unpriced > 0) return XirrResult.unavailable(t.unpriced + " holding(s) have no price, so today's value is not known");
        List<CashFlow> all = new ArrayList<>(flows);
        if (t.value.signum() > 0) all.add(new CashFlow(asOf, t.value));
        return xirr.calculate(all);
    }

    private static final int MIN_DAYS_FOR_ANNUAL_RATE = 30;

    /** Replaces the calculator's technical reasons with what they mean for this investment. */
    private static XirrResult explain(XirrResult r, List<CashFlow> flows, Terminal t, LocalDate asOf) {
        if (flows.isEmpty()) return r.available() ? r : XirrResult.unavailable("No money in or out recorded");
        boolean anyIn = flows.stream().anyMatch(f -> f.amount().signum() < 0);
        boolean anyOut = flows.stream().anyMatch(f -> f.amount().signum() > 0) || (t.value != null && t.value.signum() > 0);
        LocalDate end = t.value != null && t.value.signum() > 0 ? asOf : flows.getLast().date();
        long days = ChronoUnit.DAYS.between(flows.getFirst().date(), end);
        if (!anyIn) return XirrResult.unavailable("No purchase is recorded (bought before your records start, or received through a corporate action that is not recorded)");
        if (!anyOut && t.unpriced == 0) return XirrResult.unavailable("Nothing has come back yet and nothing is held");
        if (days < MIN_DAYS_FOR_ANNUAL_RATE && t.unpriced == 0) {
            return XirrResult.unavailable("Held for " + days + " day(s): too short for a meaningful annual rate; see the return column");
        }
        if (!r.available() && r.reason() != null && r.reason().startsWith("No annual rate")) {
            return XirrResult.unavailable("These cash flows have no sensible annual rate (for example an extreme gain or loss over a short time); see the return column");
        }
        return r;
    }

    private static BigDecimal gain(List<CashFlow> flows, Terminal t) {
        if (t.value == null) return null;
        return FinancialMath.money(ReturnsMath.moneyOut(flows).add(t.value).subtract(ReturnsMath.moneyIn(flows)));
    }

    private static BigDecimal pct(XirrResult r) {
        return r.available() ? r.rate().multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_EVEN) : null;
    }

    private static BigDecimal money(BigDecimal v) { return FinancialMath.money(v); }

    /** Ledger rows as movements, with the cost carried by linked legs and the members on their other side. */
    private Map<Long, Movement> movements(List<LedgerTransaction> txns) {
        Map<Long, Movement> out = new LinkedHashMap<>();
        Map<PositionKey, Map<Long, List<CarriedLot>>> carriedCache = new HashMap<>();
        for (LedgerTransaction t : txns) {
            BigDecimal fx = t.getFxRate() == null ? BigDecimal.ONE : t.getFxRate();
            BigDecimal net = t.getNetAmount() == null ? BigDecimal.ZERO : FinancialMath.money(t.getNetAmount().multiply(fx));
            BigDecimal carried = null;
            Set<Long> counterparts = Set.of();
            if (t.getType().effect() == TransactionEffect.LINKED_MOVE) {
                if (t.getLeg() == Leg.OUT) {
                    carried = carriedCost(t, carriedCache);
                    counterparts = ledger.findActiveLinkedTo(List.of(t.getId())).stream().map(LedgerTransaction::getFamilyMemberId).collect(Collectors.toSet());
                } else if (t.getLinkedTransactionId() != null) {
                    LedgerTransaction src = ledger.findById(t.getLinkedTransactionId()).orElse(null);
                    if (src != null) {
                        carried = carriedCost(src, carriedCache);
                        counterparts = Set.of(src.getFamilyMemberId());
                    }
                }
            }
            out.put(t.getId(), new Movement(t.getId(), t.getFamilyMemberId(), t.getInstrumentId(), t.getType(), t.getLeg(), t.getTradeDate(),
                    net, carried, counterparts));
        }
        return out;
    }

    private BigDecimal carriedCost(LedgerTransaction out, Map<PositionKey, Map<Long, List<CarriedLot>>> cache) {
        PositionKey key = new PositionKey(out.getFamilyMemberId(), out.getAccountId(), out.getInstrumentId());
        List<CarriedLot> lots = cache.computeIfAbsent(key, k -> calculation.replayOnly(k).carriedOut()).get(out.getId());
        if (lots == null) return null;
        return FinancialMath.money(lots.stream().map(CarriedLot::costBase).reduce(BigDecimal.ZERO, BigDecimal::add));
    }
}
