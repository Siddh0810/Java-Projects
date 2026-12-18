package com.familywealth.insights.planners;

import com.familywealth.insights.InsightsSupport;
import com.familywealth.insights.allocation.AllocationMath;
import com.familywealth.insights.allocation.AllocationMath.AssetClass;
import com.familywealth.insights.allocation.AllocationService;
import com.familywealth.insights.goals.GoalMath;
import com.familywealth.insights.goals.GoalService;
import com.familywealth.networth.NetWorthItem;
import com.familywealth.networth.NetWorthService;
import jakarta.validation.constraints.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

/** What-if (market falls), loan prepayment and retirement planning on the family's own figures. Calculations only. */
@Service
public class PlannerService {
    private final AllocationService allocation;
    private final NetWorthService netWorth;
    private final GoalService goals;
    private final InsightsSupport support;

    public PlannerService(AllocationService allocation, NetWorthService netWorth, GoalService goals, InsightsSupport support) {
        this.allocation = allocation;
        this.netWorth = netWorth;
        this.goals = goals;
        this.support = support;
    }

    // ================================================================== what if

    public record ClassImpact(AssetClass assetClass, BigDecimal before, BigDecimal fallPct, BigDecimal after) {}

    public record GoalImpact(Long id, String name, BigDecimal corpusBefore, BigDecimal corpusAfter, BigDecimal fundedBefore, BigDecimal fundedAfter,
                             GoalMath.Status statusBefore, GoalMath.Status statusAfter, BigDecimal extraSipAfter) {}

    public record WhatIf(List<ClassImpact> classes, BigDecimal netWorthBefore, BigDecimal netWorthAfter, BigDecimal change, List<GoalImpact> goals, List<String> notes) {}

    @Transactional(readOnly = true)
    public WhatIf whatIf(Set<Long> scope, Map<AssetClass, BigDecimal> falls) {
        LocalDate today = LocalDate.now();
        var mix = allocation.allocation(scope, null).plan();
        List<ClassImpact> classes = new ArrayList<>();
        BigDecimal loss = BigDecimal.ZERO;
        for (var r : mix.rows()) {
            BigDecimal f = falls.getOrDefault(r.assetClass(), BigDecimal.ZERO);
            BigDecimal after = PlannerMath.afterFall(r.value(), f);
            loss = loss.add(r.value().subtract(after));
            classes.add(new ClassImpact(r.assetClass(), r.value(), f, after));
        }
        var nw = netWorth.overview(scope, today);
        // Asset class of everything a goal can be linked to.
        Map<Long, AssetClass> holdingClass = new HashMap<>();
        for (var p : support.positions(scope).priced()) {
            var i = p.instrument();
            holdingClass.put(p.holding().holdingId(), AllocationMath.of(i.getAssetType(), i.getFundCategory(), i.getName()));
        }
        Map<Long, AssetClass> itemClass = new HashMap<>();
        for (var i : nw.items()) if (i.kind() == NetWorthItem.Kind.ASSET) itemClass.put(i.id(), AllocationMath.of(i.category()));
        List<GoalImpact> impacts = new ArrayList<>();
        for (var g : goals.goals().goals()) {
            BigDecimal before = BigDecimal.ZERO, after = BigDecimal.ZERO;
            List<GoalMath.Sip> sips = new ArrayList<>();
            for (var l : g.links()) {
                if (l.monthly() != null) sips.add(new GoalMath.Sip(l.monthly(), null));
                if (l.value() == null) continue;
                AssetClass c = switch (l.kind()) {
                    case HOLDING -> holdingClass.getOrDefault(l.refId(), AssetClass.OTHER);
                    case NET_WORTH -> itemClass.getOrDefault(l.refId(), AssetClass.OTHER);
                    case SIP -> AssetClass.OTHER;
                };
                before = before.add(l.value());
                after = after.add(PlannerMath.afterFall(l.value(), falls.getOrDefault(c, BigDecimal.ZERO)));
            }
            var pb = GoalMath.project(g.targetAmount(), g.targetDate(), g.inflationPct(), g.expectedReturnPct(), before, sips, today);
            var pa = GoalMath.project(g.targetAmount(), g.targetDate(), g.inflationPct(), g.expectedReturnPct(), after, sips, today);
            impacts.add(new GoalImpact(g.id(), g.name(), pb.corpus(), pa.corpus(), pb.fundedPct(), pa.fundedPct(), pb.status(), pa.status(), pa.extraMonthlySip()));
        }
        List<String> notes = List.of(
                "A sudden fall applied to today's values; loans are unchanged. Markets have recovered from past falls, but not on a fixed timetable.",
                "Goals assume their SIPs continue and their investments grow at the goal's expected return after the fall.");
        return new WhatIf(classes, nw.netWorth(), nw.netWorth().subtract(loss), loss.negate(), impacts, notes);
    }

    // ================================================================== loans

    public record LoanItem(Long id, String name, String memberName, String category, BigDecimal outstanding, BigDecimal interestRatePct, BigDecimal emi) {}

    @Transactional(readOnly = true)
    public List<LoanItem> loans(Set<Long> scope) {
        return netWorth.overview(scope, LocalDate.now()).items().stream()
                .filter(i -> i.kind() == NetWorthItem.Kind.LIABILITY && i.closedOn() == null)
                .map(i -> new LoanItem(i.id(), i.name(), i.memberName(), i.categoryLabel(), i.familyShare(), i.interestRatePct(), i.emi())).toList();
    }

    public record LoanRequest(@NotNull @DecimalMin(value = "1") @Digits(integer = 14, fraction = 2) BigDecimal outstanding,
                              @NotNull @DecimalMin("0") @DecimalMax("50") BigDecimal annualRatePct,
                              @NotNull @DecimalMin(value = "1") @Digits(integer = 12, fraction = 2) BigDecimal emi,
                              @NotNull @DecimalMin("0") @Digits(integer = 14, fraction = 2) BigDecimal prepayment,
                              @DecimalMin("0") @DecimalMax("30") BigDecimal investReturnPct,
                              @DecimalMin("0") @DecimalMax("50") BigDecimal taxOnGainsPct) {}

    public record LoanPlan(PlannerMath.Prepayment result, List<String> notes) {}

    public LoanPlan loan(LoanRequest r) {
        if (r.prepayment().compareTo(r.outstanding()) > 0) {
            throw new com.familywealth.common.exception.BusinessRuleException("PREPAY_TOO_BIG", "The prepayment is more than what is still owed.");
        }
        var res = PlannerMath.prepay(r.outstanding(), r.annualRatePct(), r.emi(), r.prepayment(),
                r.investReturnPct() == null ? new BigDecimal("10") : r.investReturnPct(), r.taxOnGainsPct() == null ? new BigDecimal("12.5") : r.taxOnGainsPct());
        List<String> notes = new ArrayList<>(List.of(
                "Assumes the EMI stays the same and the loan ends sooner. Interest is on the reducing balance at the annual rate / 12, as banks charge it.",
                "Investing assumes a steady return, taxed on the gain at the end; real returns vary and the loan interest saving is certain.",
                "Home loan tax benefits (section 24(b), 80C) are not included: they reduce the cost of keeping the loan."));
        if ("EMI_TOO_LOW".equals(res.better())) notes.addFirst("The EMI does not clear the loan within " + PlannerMath.MAX_MONTHS / 12 + " years at this rate: check the figures.");
        return new LoanPlan(res, notes);
    }

    // ================================================================== retirement

    public record RetirementRequest(@NotNull @Min(18) @Max(80) Integer currentAge, @NotNull @Min(30) @Max(80) Integer retireAge,
                                    @NotNull @Min(50) @Max(100) Integer lifeExpectancy,
                                    @NotNull @DecimalMin(value = "1") @Digits(integer = 10, fraction = 2) BigDecimal monthlyExpense,
                                    @NotNull @DecimalMin("0") @DecimalMax("15") BigDecimal inflationPct,
                                    @NotNull @DecimalMin("0") @DecimalMax("20") BigDecimal returnBeforePct,
                                    @NotNull @DecimalMin("0") @DecimalMax("15") BigDecimal returnAfterPct,
                                    @NotNull @DecimalMin("0") @Digits(integer = 14, fraction = 2) BigDecimal corpus,
                                    @NotNull @DecimalMin("0") @Digits(integer = 10, fraction = 2) BigDecimal monthlySip) {}

    public record RetirementPlan(PlannerMath.Retirement plan, PlannerMath.Retirement retireEarlier, PlannerMath.Retirement retireLater, List<String> notes) {}

    public RetirementPlan retirement(RetirementRequest r) {
        if (r.retireAge() < r.currentAge() || r.lifeExpectancy() <= r.retireAge()) {
            throw new com.familywealth.common.exception.BusinessRuleException("RETIREMENT_AGES", "Retirement age must be at least the current age, and life expectancy after it.");
        }
        var plan = calc(r, r.retireAge());
        var earlier = r.retireAge() - 3 >= r.currentAge() ? calc(r, r.retireAge() - 3) : null;
        var later = r.retireAge() + 3 < r.lifeExpectancy() ? calc(r, r.retireAge() + 3) : null;
        return new RetirementPlan(plan, earlier, later, List.of(
                "Expenses grow with inflation before and during retirement; the corpus earns the 'after retirement' return while it is spent.",
                "Not included: pension, rent, EPF/NPS annuities you will receive, large one-off costs, or health emergencies.",
                "A long, steady estimate. Review it every year."));
    }

    private static PlannerMath.Retirement calc(RetirementRequest r, int retireAge) {
        return PlannerMath.retirement(r.currentAge(), retireAge, r.lifeExpectancy(), r.monthlyExpense(), r.inflationPct(), r.returnBeforePct(),
                r.returnAfterPct(), r.corpus(), r.monthlySip());
    }

    public record RetirementStart(BigDecimal corpus, List<String> included) {}

    /** What could fund retirement today: investments and financial assets, not the home or other property. */
    @Transactional(readOnly = true)
    public RetirementStart retirementStart(Set<Long> scope) {
        var mix = allocation.allocation(scope, null).plan();
        BigDecimal corpus = mix.rows().stream().filter(x -> x.assetClass() != AssetClass.REAL_ESTATE).map(AllocationMath.Row::value).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new RetirementStart(PlannerMath.money(corpus), mix.rows().stream().filter(x -> x.assetClass() != AssetClass.REAL_ESTATE && x.value().signum() > 0)
                .map(x -> x.assetClass().name()).toList());
    }
}
