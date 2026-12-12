package com.familywealth.reports;

import com.familywealth.account.InvestmentAccount;
import com.familywealth.account.InvestmentAccountRepository;
import com.familywealth.common.money.FinancialMath;
import com.familywealth.family.entity.FamilyMember;
import com.familywealth.family.repository.FamilyMemberRepository;
import com.familywealth.holdings.dto.PortfolioDtos.DisposalView;
import com.familywealth.holdings.dto.PortfolioDtos.HoldingView;
import com.familywealth.holdings.service.PortfolioValuationService;
import com.familywealth.instrument.Instrument;
import com.familywealth.instrument.InstrumentRepository;
import com.familywealth.reports.CapitalGainsRules.Classification;
import com.familywealth.reports.CapitalGainsRules.Term;
import com.familywealth.transaction.domain.TransactionEffect;
import com.familywealth.transaction.entity.LedgerTransaction;
import com.familywealth.transaction.repository.LedgerTransactionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Financial-year reports: capital gains by holding period, and the dividend/IDCW income register. */
@Service
@Transactional(readOnly = true)
public class ReportsService {
    private final PortfolioValuationService valuation;
    private final LedgerTransactionRepository ledger;
    private final InstrumentRepository instruments;
    private final InvestmentAccountRepository accounts;
    private final FamilyMemberRepository members;

    public ReportsService(PortfolioValuationService valuation, LedgerTransactionRepository ledger, InstrumentRepository instruments,
                          InvestmentAccountRepository accounts, FamilyMemberRepository members) {
        this.valuation = valuation;
        this.ledger = ledger;
        this.instruments = instruments;
        this.accounts = accounts;
        this.members = members;
    }

    // ================================================================== capital gains

    public record GainRow(Long disposalId, Long memberId, String memberName, Long instrumentId, String instrumentName, String assetType,
                          String category, LocalDate acquiredOn, LocalDate soldOn, int holdingDays, BigDecimal quantity, BigDecimal cost,
                          BigDecimal proceeds, BigDecimal gain, Term term, String rule, String flag, String financialYear) {}

    public record GainTotal(Term term, String category, int sales, BigDecimal cost, BigDecimal proceeds, BigDecimal gain,
                            BigDecimal gains, BigDecimal losses) {}

    public record CapitalGains(String financialYear, List<String> availableYears, List<GainTotal> totals, List<GainRow> rows, List<String> notes) {}

    /** {@code fy} like "FY 2025-26"; null = the latest year with sales. Scope must be access-checked. */
    public CapitalGains capitalGains(Set<Long> scope, String fy) {
        List<DisposalView> all = valuation.realized(scope, null, null);
        Map<Long, Instrument> inst = byId(instruments.findAllById(all.stream().map(DisposalView::instrumentId).collect(Collectors.toSet())), Instrument::getId);
        Map<Long, String> names = memberNames(scope);
        List<String> years = all.stream().map(d -> CapitalGainsRules.financialYear(d.disposedOn())).distinct().sorted(Comparator.reverseOrder()).toList();
        String year = fy != null ? fy : years.isEmpty() ? CapitalGainsRules.financialYear(LocalDate.now()) : years.getFirst();

        List<GainRow> rows = new ArrayList<>();
        for (DisposalView d : all) {
            if (!CapitalGainsRules.financialYear(d.disposedOn()).equals(year)) continue;
            Instrument i = inst.get(d.instrumentId());
            Classification c = CapitalGainsRules.classify(d.assetType(), i == null ? null : i.getFundCategory(), d.acquiredOn(), d.disposedOn());
            rows.add(new GainRow(d.id(), d.familyMemberId(), names.get(d.familyMemberId()), d.instrumentId(), d.instrumentName(), d.assetType().name(),
                    CapitalGainsRules.label(c.category()), d.acquiredOn(), d.disposedOn(), d.holdingPeriodDays(), d.quantity(), d.costBase(),
                    d.proceedsBase(), d.realizedPnlBase(), c.term(), c.rule(), c.flag(), year));
        }
        rows.sort(Comparator.comparing(GainRow::soldOn).thenComparing(GainRow::instrumentName));

        Map<List<Object>, List<GainRow>> grouped = rows.stream().collect(Collectors.groupingBy(r -> List.of(r.term(), r.category()), LinkedHashMap::new, Collectors.toList()));
        List<GainTotal> totals = new ArrayList<>();
        grouped.forEach((k, list) -> totals.add(new GainTotal((Term) k.get(0), (String) k.get(1), list.size(), sum(list, GainRow::cost), sum(list, GainRow::proceeds),
                sum(list, GainRow::gain), sum(list.stream().filter(r -> r.gain().signum() > 0).toList(), GainRow::gain),
                sum(list.stream().filter(r -> r.gain().signum() < 0).toList(), GainRow::gain))));
        totals.sort(Comparator.comparing(GainTotal::term).thenComparing(GainTotal::category));

        List<String> notes = new ArrayList<>();
        notes.add("This report classifies gains by holding period; it does not compute tax. Rates, exemptions and set-off depend on your situation: confirm with a tax adviser.");
        notes.add("Costs and proceeds include the brokerage and taxes recorded on each trade, including STT, which the Income-tax Act does not allow as a deduction. "
                + "For a tax return, add STT back.");
        notes.add("Lots are matched first-in first-out, as the tax rules require for shares held in demat form.");
        if (rows.stream().anyMatch(r -> r.flag() != null)) notes.add("Rows marked with a flag need a check before filing (see each flag).");
        return new CapitalGains(year, years, totals, rows, notes);
    }

    // ================================================================== dividends

    public record IncomeRow(Long transactionId, LocalDate date, String financialYear, Long memberId, String memberName, String accountName,
                            Long instrumentId, String instrumentName, String type, BigDecimal gross, BigDecimal tds, BigDecimal net, boolean reinvested) {}

    public record IncomeGroup(String key, String label, int payments, BigDecimal gross, BigDecimal tds, BigDecimal net) {}

    /** Trailing-twelve-month income on an open holding against its cost. */
    public record YieldRow(Long instrumentId, String instrumentName, String memberName, BigDecimal incomeLast12Months, BigDecimal costBasis,
                           BigDecimal yieldOnCostPct, BigDecimal marketValue, BigDecimal currentYieldPct) {}

    public record Dividends(String financialYear, List<String> availableYears, BigDecimal gross, BigDecimal tds, BigDecimal net,
                            List<IncomeGroup> byMonth, List<IncomeGroup> byInstrument, List<IncomeGroup> byMember, List<IncomeRow> rows,
                            List<YieldRow> yields, List<String> notes) {}

    public Dividends dividends(Set<Long> scope, String fy) {
        List<LedgerTransaction> income = scope.isEmpty() ? List.of() : ledger.findActiveByMembers(scope).stream()
                .filter(t -> t.getType().effect() == TransactionEffect.INCOME || t.getType().effect() == TransactionEffect.INCOME_REINVEST).toList();
        Map<Long, Instrument> inst = byId(instruments.findAllById(income.stream().map(LedgerTransaction::getInstrumentId).filter(Objects::nonNull).collect(Collectors.toSet())), Instrument::getId);
        Map<Long, String> acctNames = accounts.findAllById(income.stream().map(LedgerTransaction::getAccountId).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(InvestmentAccount::getId, InvestmentAccount::getName));
        Map<Long, String> names = memberNames(scope);
        List<IncomeRow> all = income.stream().map(t -> {
            BigDecimal fx = t.getFxRate() == null ? BigDecimal.ONE : t.getFxRate();
            BigDecimal gross = FinancialMath.money(t.getGrossAmount().multiply(fx));
            BigDecimal tds = FinancialMath.money(t.getTaxes().multiply(fx));
            BigDecimal net = FinancialMath.money(gross.subtract(t.getCharges().multiply(fx)).subtract(tds));
            Instrument i = t.getInstrumentId() == null ? null : inst.get(t.getInstrumentId());
            return new IncomeRow(t.getId(), t.getTradeDate(), CapitalGainsRules.financialYear(t.getTradeDate()), t.getFamilyMemberId(),
                    names.get(t.getFamilyMemberId()), acctNames.get(t.getAccountId()), i == null ? null : i.getId(),
                    i == null ? "Account-level dividend" : i.getName(), t.getType().name(), gross, tds, net,
                    t.getType().effect() == TransactionEffect.INCOME_REINVEST);
        }).sorted(Comparator.comparing(IncomeRow::date).reversed()).toList();

        List<String> years = all.stream().map(IncomeRow::financialYear).distinct().sorted(Comparator.reverseOrder()).toList();
        String year = fy != null ? fy : years.isEmpty() ? CapitalGainsRules.financialYear(LocalDate.now()) : years.getFirst();
        List<IncomeRow> rows = all.stream().filter(r -> r.financialYear().equals(year)).toList();

        LocalDate start = CapitalGainsRules.fyStart(year);
        List<IncomeGroup> byMonth = new ArrayList<>();
        for (int m = 0; m < 12; m++) {
            LocalDate month = start.plusMonths(m);
            List<IncomeRow> in = rows.stream().filter(r -> r.date().getYear() == month.getYear() && r.date().getMonth() == month.getMonth()).toList();
            byMonth.add(group(month.toString().substring(0, 7), month.getMonth().getDisplayName(java.time.format.TextStyle.SHORT, Locale.ENGLISH) + " " + month.getYear(), in));
        }
        List<IncomeGroup> byInstrument = rows.stream().collect(Collectors.groupingBy(r -> String.valueOf(r.instrumentId()), LinkedHashMap::new, Collectors.toList()))
                .values().stream().map(l -> group(String.valueOf(l.getFirst().instrumentId()), l.getFirst().instrumentName(), l))
                .sorted(Comparator.comparing(IncomeGroup::gross).reversed()).toList();
        List<IncomeGroup> byMember = rows.stream().collect(Collectors.groupingBy(IncomeRow::memberId, LinkedHashMap::new, Collectors.toList()))
                .values().stream().map(l -> group(String.valueOf(l.getFirst().memberId()), l.getFirst().memberName(), l)).toList();

        // yield: last 12 months of income per open holding
        LocalDate since = LocalDate.now().minusYears(1);
        Map<Long, BigDecimal> ttm = new HashMap<>();
        for (IncomeRow r : all) if (r.instrumentId() != null && r.date().isAfter(since)) ttm.merge(r.instrumentId(), r.gross(), BigDecimal::add);
        List<YieldRow> yields = new ArrayList<>();
        Map<Long, List<HoldingView>> open = valuation.holdings(new PortfolioValuationService.Scope(scope, null, null, false)).stream()
                .collect(Collectors.groupingBy(HoldingView::instrumentId));
        for (var e : ttm.entrySet()) {
            List<HoldingView> hs = open.get(e.getKey());
            if (hs == null) continue;
            BigDecimal cost = hs.stream().map(HoldingView::costBasisBase).filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
            boolean priced = hs.stream().allMatch(h -> h.marketValueBase() != null);
            BigDecimal mv = priced ? hs.stream().map(HoldingView::marketValueBase).reduce(BigDecimal.ZERO, BigDecimal::add) : null;
            yields.add(new YieldRow(e.getKey(), hs.getFirst().instrumentName(), hs.size() == 1 ? hs.getFirst().memberName() : hs.size() + " holdings",
                    FinancialMath.money(e.getValue()), FinancialMath.money(cost), pct(e.getValue(), cost), mv, mv == null ? null : pct(e.getValue(), mv)));
        }
        yields.sort(Comparator.comparing(YieldRow::incomeLast12Months).reversed());

        List<String> notes = new ArrayList<>();
        notes.add("Dividends are shown gross, with any tax deducted at source (TDS) as recorded. Dividends are taxed at your slab rate; TDS is a credit against that tax.");
        if (rows.stream().anyMatch(IncomeRow::reinvested)) notes.add("Reinvested IDCW is income even though no cash was paid out; it bought more units at the declared NAV.");
        if (rows.stream().noneMatch(r -> r.tds().signum() > 0) && !rows.isEmpty()) {
            notes.add("No TDS is recorded for this year. Some broker reports show amounts as credited without TDS details; check Form 26AS / AIS.");
        }
        return new Dividends(year, years, sum(rows, IncomeRow::gross), sum(rows, IncomeRow::tds), sum(rows, IncomeRow::net),
                byMonth, byInstrument, byMember, rows, yields, notes);
    }

    // ================================================================== helpers

    private static IncomeGroup group(String key, String label, List<IncomeRow> rows) {
        return new IncomeGroup(key, label, rows.size(), sum(rows, IncomeRow::gross), sum(rows, IncomeRow::tds), sum(rows, IncomeRow::net));
    }

    private static <T> BigDecimal sum(List<T> list, Function<T, BigDecimal> f) {
        return FinancialMath.money(list.stream().map(f).filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    private static BigDecimal pct(BigDecimal part, BigDecimal whole) {
        return whole == null || whole.signum() <= 0 ? null : part.multiply(BigDecimal.valueOf(100)).divide(whole, 2, RoundingMode.HALF_EVEN);
    }

    private Map<Long, String> memberNames(Set<Long> scope) {
        return members.findAllById(scope).stream().collect(Collectors.toMap(FamilyMember::getId, FamilyMember::getFullName));
    }

    private static <T> Map<Long, T> byId(Collection<T> items, Function<T, Long> id) {
        return items.stream().collect(Collectors.toMap(id, x -> x, (a, b) -> a));
    }
}
