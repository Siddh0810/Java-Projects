package com.familywealth.insights.tax;

import com.familywealth.holdings.dto.PortfolioDtos.DisposalView;
import com.familywealth.holdings.dto.PortfolioDtos.LotView;
import com.familywealth.family.repository.FamilyMemberRepository;
import com.familywealth.holdings.service.PortfolioValuationService;
import com.familywealth.insights.InsightsSupport;
import com.familywealth.instrument.Instrument;
import com.familywealth.instrument.InstrumentRepository;
import com.familywealth.reports.CapitalGainsRules;
import com.familywealth.reports.CapitalGainsRules.Category;
import com.familywealth.transaction.domain.AssetType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Tax harvesting per family member for the current financial year. Each person has their own ₹1.25 lakh allowance. */
@Service
public class TaxHarvestService {
    private static final Set<String> EQUITY_CATEGORIES = Set.of("LARGE_CAP", "MID_CAP", "SMALL_CAP", "FLEXI_CAP", "MULTI_CAP",
            "LARGE_AND_MID_CAP", "ELSS", "INDEX", "SECTORAL");

    private final InsightsSupport support;
    private final PortfolioValuationService valuation;
    private final InstrumentRepository instruments;
    private final FamilyMemberRepository members;

    public TaxHarvestService(InsightsSupport support, PortfolioValuationService valuation, InstrumentRepository instruments, FamilyMemberRepository members) {
        this.members = members;
        this.support = support;
        this.valuation = valuation;
        this.instruments = instruments;
    }

    public record MemberTax(Long memberId, String memberName, TaxHarvestMath.Result result) {}

    public record TaxView(String financialYear, LocalDate asOf, List<MemberTax> members, List<String> notes) {}

    @Transactional(readOnly = true)
    public TaxView harvest(Set<Long> scope, LocalDate today) {
        String fy = CapitalGainsRules.financialYear(today);
        LocalDate fyStart = CapitalGainsRules.fyStart(fy);
        InsightsSupport.Positions ps = support.positions(scope);
        List<DisposalView> sold = valuation.realized(scope, fyStart, today);
        Map<Long, Instrument> ins = instruments.findAllById(sold.stream().map(DisposalView::instrumentId).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(Instrument::getId, Function.identity()));

        Map<Long, String> names = new TreeMap<>();
        Map<Long, List<TaxHarvestMath.Realized>> realized = new HashMap<>();
        for (DisposalView d : sold) {
            Instrument i = ins.get(d.instrumentId());
            var c = CapitalGainsRules.classify(d.assetType(), i == null ? null : i.getFundCategory(), d.acquiredOn(), d.disposedOn());
            Category cat = equityEtf(i) ? Category.EQUITY_FUND : c.category();
            CapitalGainsRules.Term term = equityEtf(i) ? TaxHarvestMath.equityTerm(d.acquiredOn(), d.disposedOn()) : c.term();
            realized.computeIfAbsent(d.familyMemberId(), k -> new ArrayList<>()).add(new TaxHarvestMath.Realized(cat, term, d.realizedPnlBase()));
        }
        Map<Long, List<TaxHarvestMath.HoldingInput>> holdings = new HashMap<>();
        List<String> notes = new ArrayList<>();
        for (InsightsSupport.Position p : ps.priced()) {
            var h = p.holding();
            names.put(h.familyMemberId(), h.memberName());
            Instrument i = p.instrument();
            Category cat = equityEtf(i) ? Category.EQUITY_FUND
                    : CapitalGainsRules.classify(i.getAssetType(), i.getFundCategory(), today.minusYears(2), today).category();
            boolean equity = cat == Category.LISTED_EQUITY || cat == Category.EQUITY_FUND;
            List<LotView> lots = valuation.lots(h.holdingId());
            List<TaxHarvestMath.Lot> open = lots.stream().filter(l -> l.remainingQuantity().signum() > 0)
                    .map(l -> new TaxHarvestMath.Lot(l.acquiredOn(), l.remainingQuantity(), l.remainingCostBase())).toList();
            BigDecimal unit = h.marketValueBase().divide(h.quantity(), 8, RoundingMode.HALF_EVEN);
            holdings.computeIfAbsent(h.familyMemberId(), k -> new ArrayList<>()).add(new TaxHarvestMath.HoldingInput(h.holdingId(),
                    h.instrumentName() + " (" + h.accountName() + ")", cat, equity, unit, i.getAssetType() != AssetType.MUTUAL_FUND,
                    h.marketValueBase(), h.costBasisBase(), open));
            if (i.getAssetType() == AssetType.MUTUAL_FUND && i.getFundCategory() == null) {
                notes.add(i.getName() + ": set the fund's category (equity or debt) under Instruments so it can be included.");
            }
        }
        // People who sold everything this year still have booked gains (and a used allowance) but no holding to take a name from.
        Set<Long> nameless = realized.keySet().stream().filter(m -> !names.containsKey(m)).collect(Collectors.toSet());
        if (!nameless.isEmpty()) members.findAllById(nameless).forEach(m -> names.put(m.getId(), m.getFullName()));
        String unpriced = InsightsSupport.unpricedNote(ps);
        if (unpriced != null) notes.add(unpriced);
        notes.add("Rules for sales from 23 Jul 2024: long-term gains on listed shares and equity funds are tax-free up to ₹1.25 lakh a year per person, then taxed at 12.5%; short-term gains at 20%.");
        notes.add("Selling always uses your oldest units first. Suggestions stop before any units held for 12 months or less.");
        notes.add("In India you may buy the same units back straight away to keep your investment; brokerage, STT, stamp duty and exit loads still apply.");
        notes.add("Short-term losses can offset short- or long-term gains; long-term losses only long-term gains. Unused losses carry forward 8 years if you file on time.");
        notes.add("These are estimates from the prices on record, not tax advice. Check with your tax adviser before acting.");
        List<MemberTax> out = names.entrySet().stream().map(e -> new MemberTax(e.getKey(), e.getValue(),
                TaxHarvestMath.harvest(realized.getOrDefault(e.getKey(), List.of()), holdings.getOrDefault(e.getKey(), List.of()), today))).toList();
        return new TaxView(fy, today, out, notes.stream().distinct().toList());
    }

    /** An ETF tracking an equity index is taxed as an equity fund when its category says so. */
    private static boolean equityEtf(Instrument i) {
        return i != null && i.getAssetType() == AssetType.ETF && i.getFundCategory() != null && EQUITY_CATEGORIES.contains(i.getFundCategory());
    }
}
