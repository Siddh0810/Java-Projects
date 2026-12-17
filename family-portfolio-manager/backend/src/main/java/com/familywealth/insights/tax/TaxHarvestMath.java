package com.familywealth.insights.tax;

import com.familywealth.reports.CapitalGainsRules.Category;
import com.familywealth.reports.CapitalGainsRules.Term;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.*;

/**
 * Tax harvesting for one person, under the rules for sales from 23 Jul 2024 (Budget 2024): long-term gains on listed
 * shares and equity funds are tax-free up to ₹1.25 lakh a financial year, then taxed at 12.5%; short-term at 20%.
 * Sales always use the oldest units first (FIFO), so a suggestion walks each holding's lots in that order and stops
 * before any short-term lot or any lot bought before 1 Feb 2018 (grandfathered cost, not applied here).
 * Estimates only: this is not tax advice.
 */
public final class TaxHarvestMath {
    private TaxHarvestMath() {}

    public static final BigDecimal LTCG_EXEMPTION = new BigDecimal("125000");
    public static final BigDecimal LTCG_RATE = new BigDecimal("12.5");
    public static final BigDecimal STCG_RATE = new BigDecimal("20");
    static final LocalDate GRANDFATHER_CUTOFF = LocalDate.of(2018, 2, 1);
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    public record Lot(LocalDate acquiredOn, BigDecimal quantity, BigDecimal costBase) {}

    /** wholeUnits: shares and ETFs sell in whole units; fund units to 3 decimals. */
    public record HoldingInput(Long holdingId, String name, Category category, boolean equity, BigDecimal unitPriceBase, boolean wholeUnits,
                               BigDecimal marketValueBase, BigDecimal costBasisBase, List<Lot> lotsOldestFirst) {}

    public record Realized(Category category, Term term, BigDecimal gain) {}

    public record Suggestion(Long holdingId, String name, BigDecimal units, BigDecimal saleValue, BigDecimal gain, int lots, String note) {}

    public record LossOpportunity(Long holdingId, String name, BigDecimal loss, Term firstLotTerm) {}

    public record Result(BigDecimal realizedEquityLtcg, BigDecimal realizedEquityStcg, BigDecimal realizedOtherGains, BigDecimal exemption,
                         BigDecimal exemptionLeft, List<Suggestion> suggestions, BigDecimal harvestedGain, BigDecimal taxAvoidedUpTo,
                         BigDecimal longTermGainAvailable, List<LossOpportunity> losses, BigDecimal lossesAvailable, List<String> flags) {}

    public static Result harvest(List<Realized> realized, List<HoldingInput> holdings, LocalDate today) {
        BigDecimal ltcg = BigDecimal.ZERO, stcg = BigDecimal.ZERO, other = BigDecimal.ZERO;
        for (Realized r : realized) {
            boolean eq = r.category() == Category.LISTED_EQUITY || r.category() == Category.EQUITY_FUND;
            if (eq && r.term() == Term.LONG_TERM) ltcg = ltcg.add(r.gain());
            else if (eq && r.term() == Term.SHORT_TERM) stcg = stcg.add(r.gain());
            else other = other.add(r.gain());
        }
        BigDecimal left = LTCG_EXEMPTION.subtract(ltcg.max(BigDecimal.ZERO)).max(BigDecimal.ZERO);
        BigDecimal budget = left;
        List<Suggestion> suggestions = new ArrayList<>();
        List<String> flags = new ArrayList<>();
        BigDecimal available = BigDecimal.ZERO;

        // Holdings with the most long-term gain first, so the allowance is used with the fewest sales.
        record Plan(HoldingInput h, List<Lot> ltLots, BigDecimal ltGain, String stop) {}
        List<Plan> plans = new ArrayList<>();
        for (HoldingInput h : holdings) {
            if (!h.equity() || h.unitPriceBase() == null) continue;
            List<Lot> lt = new ArrayList<>();
            BigDecimal gain = BigDecimal.ZERO;
            String stop = null;
            for (Lot l : h.lotsOldestFirst()) {
                if (l.quantity().signum() <= 0) continue;
                if (l.acquiredOn().isBefore(GRANDFATHER_CUTOFF)) { stop = "has units bought before 1 Feb 2018 (grandfathered cost applies; check with your tax adviser)"; break; }
                if (equityTerm(l.acquiredOn(), today) != Term.LONG_TERM) break;   // FIFO would sell short-term units next
                lt.add(l);
                gain = gain.add(h.unitPriceBase().multiply(l.quantity()).subtract(l.costBase()));
            }
            if (stop != null && lt.isEmpty()) flags.add(h.name() + " " + stop + ".");
            available = available.add(gain.max(BigDecimal.ZERO));
            if (!lt.isEmpty()) plans.add(new Plan(h, lt, gain, stop));
        }
        plans.sort(Comparator.comparing(Plan::ltGain).reversed());
        for (Plan p : plans) {
            if (budget.signum() <= 0) break;
            BigDecimal units = BigDecimal.ZERO, gain = BigDecimal.ZERO, value = BigDecimal.ZERO;
            int lotsUsed = 0;
            for (Lot l : p.ltLots()) {
                BigDecimal unitCost = l.costBase().divide(l.quantity(), 8, RoundingMode.HALF_EVEN);
                BigDecimal perUnit = p.h().unitPriceBase().subtract(unitCost);
                BigDecimal take;
                if (perUnit.signum() <= 0) take = l.quantity();               // a loss lot: selling it only helps
                else {
                    BigDecimal room = budget.subtract(gain);
                    if (room.signum() <= 0) break;
                    take = room.divide(perUnit, p.h().wholeUnits() ? 0 : 3, RoundingMode.FLOOR).min(l.quantity());
                    if (p.h().wholeUnits()) take = take.setScale(0, RoundingMode.FLOOR);
                }
                if (take.signum() <= 0) break;
                units = units.add(take);
                gain = gain.add(perUnit.multiply(take));
                value = value.add(p.h().unitPriceBase().multiply(take));
                lotsUsed++;
                if (take.compareTo(l.quantity()) < 0) break;
            }
            if (units.signum() <= 0 || gain.signum() <= 0) continue;
            gain = gain.setScale(2, RoundingMode.HALF_EVEN);
            budget = budget.subtract(gain);
            suggestions.add(new Suggestion(p.h().holdingId(), p.h().name(), units.stripTrailingZeros(), value.setScale(2, RoundingMode.HALF_EVEN), gain, lotsUsed,
                    p.stop() == null ? null : "Stop here: the next units " + p.stop()));
        }
        BigDecimal harvested = suggestions.stream().map(Suggestion::gain).reduce(BigDecimal.ZERO, BigDecimal::add);

        List<LossOpportunity> losses = new ArrayList<>();
        for (HoldingInput h : holdings) {
            if (h.marketValueBase() == null || h.costBasisBase() == null) continue;
            BigDecimal pnl = h.marketValueBase().subtract(h.costBasisBase());
            if (pnl.signum() >= 0 || h.lotsOldestFirst().isEmpty()) continue;
            Lot first = h.lotsOldestFirst().getFirst();
            Term t = h.equity() ? equityTerm(first.acquiredOn(), today) : Term.UNCLASSIFIED;
            losses.add(new LossOpportunity(h.holdingId(), h.name(), pnl.negate().setScale(2, RoundingMode.HALF_EVEN), t));
        }
        losses.sort(Comparator.comparing(LossOpportunity::loss).reversed());
        BigDecimal lossTotal = losses.stream().map(LossOpportunity::loss).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new Result(scale(ltcg), scale(stcg), scale(other), LTCG_EXEMPTION, scale(left), suggestions, scale(harvested),
                harvested.multiply(LTCG_RATE).divide(HUNDRED, 2, RoundingMode.HALF_EVEN), scale(available), losses, scale(lossTotal), flags);
    }

    /** Listed shares and equity funds are long term when sold more than 12 months after purchase (same rule as the gains report). */
    static Term equityTerm(LocalDate acquired, LocalDate sold) {
        return sold.isAfter(acquired.plusMonths(12)) ? Term.LONG_TERM : Term.SHORT_TERM;
    }

    private static BigDecimal scale(BigDecimal v) { return v.setScale(2, RoundingMode.HALF_EVEN); }
}
