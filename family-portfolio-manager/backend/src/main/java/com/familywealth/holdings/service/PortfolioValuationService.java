package com.familywealth.holdings.service;

import com.familywealth.account.InvestmentAccount;
import com.familywealth.account.InvestmentAccountRepository;
import com.familywealth.common.exception.NotFoundException;
import com.familywealth.config.AppProperties;
import com.familywealth.family.entity.FamilyMember;
import com.familywealth.family.repository.FamilyMemberRepository;
import com.familywealth.family.service.AccessControlService;
import com.familywealth.holdings.dto.PortfolioDtos.*;
import com.familywealth.holdings.entity.Holding;
import com.familywealth.holdings.repository.AcquisitionLotRepository;
import com.familywealth.holdings.repository.HoldingRepository;
import com.familywealth.holdings.repository.LotDisposalRepository;
import com.familywealth.instrument.Instrument;
import com.familywealth.instrument.InstrumentRepository;
import com.familywealth.marketdata.DataQuality;
import com.familywealth.marketdata.PriceLookupService;
import com.familywealth.marketdata.PriceQuote;
import com.familywealth.transaction.domain.AssetType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.familywealth.common.money.FinancialMath.*;

/**
 * Values derived holdings using normalized prices. It does not know which provider supplied a
 * price. Unpriced holdings are excluded from market-value totals and flagged; they are never
 * valued at zero, and the summary reports valuationComplete=false.
 */
@Service
public class PortfolioValuationService {
    private final HoldingRepository holdings;
    private final AcquisitionLotRepository lots;
    private final LotDisposalRepository disposals;
    private final InstrumentRepository instruments;
    private final InvestmentAccountRepository accounts;
    private final FamilyMemberRepository members;
    private final PriceLookupService prices;
    private final AccessControlService access;
    private final String baseCurrency;
    private final com.familywealth.transaction.repository.LedgerTransactionRepository ledger;

    public PortfolioValuationService(HoldingRepository holdings, AcquisitionLotRepository lots, LotDisposalRepository disposals,
                                     InstrumentRepository instruments, InvestmentAccountRepository accounts,
                                     FamilyMemberRepository members, PriceLookupService prices, AccessControlService access,
                                     AppProperties props, com.familywealth.transaction.repository.LedgerTransactionRepository ledger) {
        this.ledger = ledger;
        this.holdings = holdings;
        this.lots = lots;
        this.disposals = disposals;
        this.instruments = instruments;
        this.accounts = accounts;
        this.members = members;
        this.prices = prices;
        this.access = access;
        this.baseCurrency = props.baseCurrency();
    }

    public record Scope(Collection<Long> memberIds, Long accountId, AssetType assetType, boolean includeClosed) {}

    @Transactional(readOnly = true)
    public List<HoldingView> holdings(Scope scope) {
        Set<Long> memberScope = access.resolveScope(scope.memberIds());
        if (memberScope.isEmpty()) return List.of();
        List<Holding> list = holdings.findByMembers(memberScope).stream()
                .filter(h -> scope.accountId() == null || h.getAccountId().equals(scope.accountId()))
                .filter(h -> scope.includeClosed() || h.getQuantity().signum() != 0)
                .toList();
        Map<Long, Instrument> inst = byId(instruments.findAllById(ids(list, Holding::getInstrumentId)), Instrument::getId);
        list = list.stream().filter(h -> scope.assetType() == null || inst.get(h.getInstrumentId()).getAssetType() == scope.assetType()).toList();
        Map<Long, InvestmentAccount> acc = byId(accounts.findAllById(ids(list, Holding::getAccountId)), InvestmentAccount::getId);
        Map<Long, FamilyMember> mem = byId(members.findAllById(ids(list, Holding::getFamilyMemberId)), FamilyMember::getId);
        Map<Long, PriceQuote> quotes = prices.latest(ids(list, Holding::getInstrumentId));
        Map<String, Optional<BigDecimal>> fxCache = new HashMap<>();

        List<HoldingView> views = new ArrayList<>();
        for (Holding h : list) {
            Instrument i = inst.get(h.getInstrumentId());
            PriceQuote q = quotes.get(h.getInstrumentId());
            BigDecimal mv = null, unrealized = null, unrealizedPct = null, fxRate = null;
            String status;
            if (h.getQuantity().signum() == 0) {
                status = "CLOSED";
            } else if (q == null) {
                status = "NO_PRICE";
            } else {
                Optional<BigDecimal> fx = fxCache.computeIfAbsent(q.currency(), prices::fxToBase);
                if (fx.isEmpty()) {
                    status = "NO_FX_RATE";
                } else {
                    fxRate = fx.get();
                    mv = money(h.getQuantity().multiply(q.price(), MC).multiply(fxRate, MC));
                    unrealized = mv.subtract(h.getCostBasisBase());
                    unrealizedPct = percent(unrealized, h.getCostBasisBase());
                    status = q.effectiveQuality().name();
                }
            }
            FamilyMember m = mem.get(h.getFamilyMemberId());
            InvestmentAccount a = acc.get(h.getAccountId());
            views.add(new HoldingView(h.getId(), h.getFamilyMemberId(), m == null ? null : m.getFullName(), h.getAccountId(),
                    a == null ? null : a.getName(), i.getId(), i.getName(), i.getSymbol(), i.getExchange(), i.getSchemeCode(),
                    i.getAssetType(), i.getFundCategory(), i.getSector(), i.getCurrency(),
                    h.getQuantity(), h.getAverageCost(), report(h.getCostBasis()), report(h.getCostBasisBase()),
                    q == null ? null : q.price(), q == null ? null : q.priceDate(), q == null ? DataQuality.MISSING : q.effectiveQuality(),
                    q == null ? null : q.provider(), q == null ? null : q.fetchedAt(),
                    fxRate, report(mv), report(unrealized), unrealizedPct == null ? null : unrealizedPct.setScale(2, ROUNDING),
                    report(h.getRealizedPnlBase()), report(h.getIncomeBase()), report(h.getExpensedChargesBase()), null,
                    status, h.getFirstAcquiredOn(), h.getLastTransactionOn()));
        }
        BigDecimal totalMv = views.stream().map(HoldingView::marketValueBase).filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
        return views.stream().map(v -> withWeight(v, totalMv))
                .sorted(Comparator.comparing((HoldingView v) -> v.marketValueBase() == null ? BigDecimal.valueOf(-1) : v.marketValueBase()).reversed())
                .toList();
    }

    @Transactional(readOnly = true)
    public PortfolioSummary summary(Collection<Long> memberIds) {
        Set<Long> scope = access.resolveScope(memberIds);
        List<HoldingView> all = holdings(new Scope(scope, null, null, true));
        List<HoldingView> open = all.stream().filter(v -> v.quantity().signum() != 0).toList();
        List<HoldingView> priced = open.stream().filter(v -> v.marketValueBase() != null).toList();

        BigDecimal invested = sum(open, HoldingView::costBasisBase);
        BigDecimal pricedCost = sum(priced, HoldingView::costBasisBase);
        BigDecimal mv = sum(priced, HoldingView::marketValueBase);
        BigDecimal unrealized = sum(priced, HoldingView::unrealizedPnlBase);
        BigDecimal realized = sum(all, HoldingView::realizedPnlBase);
        BigDecimal income = sum(all, HoldingView::incomeBase);
        BigDecimal charges = sum(all, HoldingView::expensedChargesBase);
        BigDecimal taxes = holdings.findByMembers(scope).stream().map(Holding::getTaxesWithheldBase).reduce(BigDecimal.ZERO, BigDecimal::add);
        // Fees/taxes charged to an account and dividends received into it belong to no holding but are part of total P&L.
        List<com.familywealth.snapshot.AccountLevelEntry> accountLevel = com.familywealth.snapshot.AccountLevelEntry.of(ledger.findAccountLevelPnl(scope));
        BigDecimal accountIncome = accountLevel.stream().map(com.familywealth.snapshot.AccountLevelEntry::incomeBase).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal accountExpense = accountLevel.stream().map(com.familywealth.snapshot.AccountLevelEntry::expenseBase).reduce(BigDecimal.ZERO, BigDecimal::add);
        income = income.add(accountIncome);
        charges = charges.add(accountExpense);
        taxes = taxes.add(accountLevel.stream().map(com.familywealth.snapshot.AccountLevelEntry::taxesWithheldBase).reduce(BigDecimal.ZERO, BigDecimal::add));
        int stale = (int) open.stream().filter(v -> v.priceQuality() == DataQuality.STALE).count();
        int unpriced = open.size() - priced.size();
        LocalDate oldest = priced.stream().map(HoldingView::priceDate).filter(Objects::nonNull).min(LocalDate::compareTo).orElse(null);

        List<String> notes = new ArrayList<>();
        if (unpriced > 0) notes.add(unpriced + " holding(s) have no usable price and are excluded from market value and unrealized P&L.");
        if (stale > 0) notes.add(stale + " holding(s) are valued with stale prices.");
        if (priced.stream().anyMatch(v -> v.priceQuality() == DataQuality.MANUAL)) notes.add("Some holdings use manually entered valuations.");
        if (accountExpense.signum() != 0 || accountIncome.signum() != 0) {
            notes.add("Includes account-level entries not tied to a holding: " + report(accountExpense).toPlainString() + " of fees/taxes and "
                    + report(accountIncome).toPlainString() + " of dividends received.");
        }
        notes.add("Realized P&L uses FIFO lot matching. Income is gross of tax withheld. Brokerage and taxes on trades are included in cost/proceeds.");

        Map<String, List<HoldingView>> byType = all.stream().collect(Collectors.groupingBy(v -> v.assetType().name(), TreeMap::new, Collectors.toList()));
        Map<String, List<HoldingView>> byMember = all.stream().collect(Collectors.groupingBy(v -> String.valueOf(v.familyMemberId()), TreeMap::new, Collectors.toList()));

        return new PortfolioSummary(baseCurrency, Instant.now(), scope.stream().sorted().toList(),
                report(invested), report(mv), report(unrealized), percent(unrealized, pricedCost) == null ? null : percent(unrealized, pricedCost).setScale(2, ROUNDING),
                report(realized), report(income), report(taxes), report(charges),
                report(unrealized.add(realized).add(income).subtract(charges)),
                open.size(), priced.size(), unpriced, stale, unpriced == 0, oldest,
                buckets(byType, mv, k -> k), buckets(byMember, mv, k -> byMember.get(k).getFirst().memberName()), notes);
    }

    @Transactional(readOnly = true)
    public List<LotView> lots(Long holdingId) {
        Holding h = holdings.findById(holdingId).orElseThrow(() -> new NotFoundException("Holding", holdingId));
        access.assertCanView(h.getFamilyMemberId());
        return lots.findByHoldingIdOrderByAcquiredOnAscLotSequenceAsc(holdingId).stream()
                .map(l -> new LotView(l.getId(), l.getSourceTransactionId(), l.getLotSequence(), l.getAcquiredOn(), l.getOrigin(),
                        l.getOriginalQuantity(), l.getRemainingQuantity(), report(l.getOriginalCost()), report(l.getRemainingCost()),
                        report(l.getRemainingCostBase()))).toList();
    }

    /** Realized lot-level gains in a date range (basis for the capital gains report). */
    @Transactional(readOnly = true)
    public List<DisposalView> realized(Collection<Long> memberIds, LocalDate from, LocalDate to) {
        if (from != null && to != null && from.isAfter(to)) throw new com.familywealth.common.exception.BusinessRuleException("INVALID_DATE_RANGE", "From date is after to date");
        Set<Long> scope = access.resolveScope(memberIds);
        if (scope.isEmpty()) return List.of();
        Map<Long, Holding> hs = byId(holdings.findByMembers(scope), Holding::getId);
        if (hs.isEmpty()) return List.of();
        Map<Long, Instrument> inst = byId(instruments.findAllById(ids(hs.values(), Holding::getInstrumentId)), Instrument::getId);
        return disposals.findForHoldingsBetween(hs.keySet(), from == null ? LocalDate.of(1900, 1, 1) : from, to == null ? LocalDate.of(9999, 12, 31) : to)
                .stream().map(d -> {
                    Holding h = hs.get(d.getHoldingId());
                    Instrument i = inst.get(h.getInstrumentId());
                    return new DisposalView(d.getId(), h.getId(), h.getFamilyMemberId(), i.getId(), i.getName(), i.getAssetType(),
                            d.getDisposalTransactionId(), d.getAcquiredOn(), d.getDisposedOn(), d.getQuantity(), report(d.getCostBase()),
                            report(d.getProceedsBase()), report(d.getRealizedPnlBase()), d.getHoldingPeriodDays());
                }).toList();
    }

    // ------------------------------------------------------------------------------------------

    private static HoldingView withWeight(HoldingView v, BigDecimal totalMv) {
        BigDecimal w = v.marketValueBase() == null ? null : percent(v.marketValueBase(), totalMv);
        return new HoldingView(v.holdingId(), v.familyMemberId(), v.memberName(), v.accountId(), v.accountName(), v.instrumentId(),
                v.instrumentName(), v.symbol(), v.exchange(), v.schemeCode(), v.assetType(), v.category(), v.sector(), v.currency(),
                v.quantity(), v.averageCost(), v.costBasis(), v.costBasisBase(), v.price(), v.priceDate(), v.priceQuality(),
                v.priceProvider(), v.priceFetchedAt(), v.fxRate(), v.marketValueBase(), v.unrealizedPnlBase(), v.unrealizedPnlPct(),
                v.realizedPnlBase(), v.incomeBase(), v.expensedChargesBase(), w == null ? null : w.setScale(2, ROUNDING),
                v.valuationStatus(), v.firstAcquiredOn(), v.lastTransactionOn());
    }

    private static List<Bucket> buckets(Map<String, List<HoldingView>> groups, BigDecimal totalMv, Function<String, String> label) {
        List<Bucket> out = new ArrayList<>();
        groups.forEach((k, list) -> {
            List<HoldingView> open = list.stream().filter(v -> v.quantity().signum() != 0).toList();
            BigDecimal mv = sum(open, HoldingView::marketValueBase);
            out.add(new Bucket(k, label.apply(k), report(sum(open, HoldingView::costBasisBase)), report(mv),
                    report(sum(open, HoldingView::unrealizedPnlBase)), report(sum(list, HoldingView::realizedPnlBase)),
                    report(sum(list, HoldingView::incomeBase)), open.size(),
                    (int) open.stream().filter(v -> v.marketValueBase() == null).count(),
                    percent(mv, totalMv) == null ? null : percent(mv, totalMv).setScale(2, ROUNDING)));
        });
        return out;
    }

    private static BigDecimal sum(Collection<HoldingView> list, Function<HoldingView, BigDecimal> f) {
        return list.stream().map(f).filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static <T> Set<Long> ids(Collection<T> list, Function<T, Long> f) {
        return list.stream().map(f).collect(Collectors.toSet());
    }

    private static <T> Map<Long, T> byId(Collection<T> list, Function<T, Long> f) {
        return list.stream().collect(Collectors.toMap(f, Function.identity()));
    }
}
