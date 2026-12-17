package com.familywealth.insights.costs;

import com.familywealth.audit.AuditService;
import com.familywealth.common.exception.BusinessRuleException;
import com.familywealth.common.exception.NotFoundException;
import com.familywealth.insights.InsightsSupport;
import com.familywealth.instrument.Instrument;
import com.familywealth.instrument.InstrumentRepository;
import com.familywealth.transaction.domain.AssetType;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.*;

/** Expense ratios of the family's funds, what they cost a year, and what regular plans cost over direct ones. */
@Service
public class CostService {
    static final int YEARS = 10;
    private final NamedParameterJdbcTemplate jdbc;
    private final InsightsSupport support;
    private final InstrumentRepository instruments;
    private final AuditService audit;

    public CostService(NamedParameterJdbcTemplate jdbc, InsightsSupport support, InstrumentRepository instruments, AuditService audit) {
        this.jdbc = jdbc;
        this.support = support;
        this.instruments = instruments;
        this.audit = audit;
    }

    public record CostRequest(@NotNull @DecimalMin("0") @DecimalMax("5") @Digits(integer = 1, fraction = 3) BigDecimal expenseRatioPct,
                              @DecimalMin("0") @DecimalMax("5") @Digits(integer = 1, fraction = 3) BigDecimal directExpenseRatioPct) {}

    public record FundCost(Long instrumentId, String name, CostMath.Plan plan, BigDecimal value, BigDecimal expenseRatioPct,
                           BigDecimal directExpenseRatioPct, BigDecimal annualCost, BigDecimal extraPerYear, BigDecimal extraOverYears) {}

    public record CostView(List<FundCost> funds, BigDecimal totalValue, BigDecimal totalAnnualCost, BigDecimal weightedTerPct,
                           BigDecimal regularValue, BigDecimal extraOverYears, int years, BigDecimal assumedReturnPct, int missingTer, List<String> notes) {}

    @Transactional(readOnly = true)
    public CostView costs(Set<Long> scope, BigDecimal grossReturnPct) {
        BigDecimal r = grossReturnPct == null ? new BigDecimal("12") : grossReturnPct;
        InsightsSupport.Positions ps = support.positions(scope);
        Map<Long, BigDecimal[]> ters = new HashMap<>();
        jdbc.query("select instrument_id, expense_ratio_pct, direct_expense_ratio_pct from fund_costs where household_id = :h",
                new MapSqlParameterSource("h", support.household()), rs -> { ters.put(rs.getLong(1), new BigDecimal[]{rs.getBigDecimal(2), rs.getBigDecimal(3)}); });
        Map<Long, BigDecimal> value = new LinkedHashMap<>();
        Map<Long, Instrument> ins = new HashMap<>();
        for (InsightsSupport.Position p : ps.priced()) {
            AssetType t = p.instrument().getAssetType();
            if (t != AssetType.MUTUAL_FUND && t != AssetType.ETF) continue;
            value.merge(p.instrument().getId(), p.value(), BigDecimal::add);
            ins.put(p.instrument().getId(), p.instrument());
        }
        List<FundCost> out = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO, annual = BigDecimal.ZERO, regular = BigDecimal.ZERO, extra = BigDecimal.ZERO;
        List<BigDecimal[]> weights = new ArrayList<>();
        int missing = 0;
        for (var e : value.entrySet()) {
            Instrument i = ins.get(e.getKey());
            CostMath.Plan plan = CostMath.plan(i.getPlanType(), i.getName());
            BigDecimal[] t = ters.get(e.getKey());
            BigDecimal ter = t == null ? null : t[0], direct = t == null ? null : t[1];
            BigDecimal cost = ter == null ? null : CostMath.annualCost(e.getValue(), ter);
            BigDecimal perYear = null, over = null;
            if (plan == CostMath.Plan.REGULAR && ter != null && direct != null && ter.compareTo(direct) > 0) {
                perYear = CostMath.annualCost(e.getValue(), ter.subtract(direct));
                over = CostMath.extraOverYears(e.getValue(), r, ter, direct, YEARS);
                extra = extra.add(over);
            }
            if (ter == null) missing++; else { annual = annual.add(cost); weights.add(new BigDecimal[]{e.getValue(), ter}); }
            if (plan == CostMath.Plan.REGULAR) regular = regular.add(e.getValue());
            total = total.add(e.getValue());
            out.add(new FundCost(i.getId(), i.getName(), plan, e.getValue(), ter, direct, cost, perYear, over));
        }
        out.sort(Comparator.comparing(FundCost::value).reversed());
        List<String> notes = new ArrayList<>();
        String unpriced = InsightsSupport.unpricedNote(ps);
        if (unpriced != null) notes.add(unpriced);
        if (missing > 0) notes.add(missing + " fund(s) have no expense ratio yet: enter it from the fund's fact sheet or AMFI's TER page.");
        notes.add("The 10-year figures assume a " + r.stripTrailingZeros().toPlainString() + "% a year return before costs, the same for both plans.");
        notes.add("Switching from a regular to a direct plan is a sale and a new purchase: it can create capital gains tax and exit loads. Check before switching.");
        return new CostView(out, total, annual, CostMath.weightedTer(weights), regular, extra, YEARS, r, missing, notes);
    }

    @Transactional
    public void setCost(Long instrumentId, CostRequest req) {
        support.assertCanWrite();
        Instrument i = instruments.findVisible(instrumentId, support.household()).orElseThrow(() -> new NotFoundException("Instrument", instrumentId));
        if (i.getAssetType() != AssetType.MUTUAL_FUND && i.getAssetType() != AssetType.ETF) {
            throw new BusinessRuleException("NOT_A_FUND", "Expense ratios are for mutual funds and ETFs");
        }
        jdbc.update("""
                insert into fund_costs (household_id, instrument_id, expense_ratio_pct, direct_expense_ratio_pct, updated_at) values (:h, :i, :t, :d, now())
                on conflict (household_id, instrument_id) do update set expense_ratio_pct = excluded.expense_ratio_pct,
                    direct_expense_ratio_pct = excluded.direct_expense_ratio_pct, updated_at = now()""",
                new MapSqlParameterSource("h", support.household()).addValue("i", instrumentId).addValue("t", req.expenseRatioPct()).addValue("d", req.directExpenseRatioPct()));
        audit.record("FUND_COST", instrumentId, "SET", null, Map.of("ter", req.expenseRatioPct()), null);
    }

    @Transactional
    public void clearCost(Long instrumentId) {
        support.assertCanWrite();
        jdbc.update("delete from fund_costs where household_id = :h and instrument_id = :i", new MapSqlParameterSource("h", support.household()).addValue("i", instrumentId));
    }
}
