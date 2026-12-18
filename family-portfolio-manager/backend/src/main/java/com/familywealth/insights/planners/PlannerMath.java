package com.familywealth.insights.planners;

import com.familywealth.insights.goals.GoalMath;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;

/**
 * Loan prepayment and retirement arithmetic, month by month in BigDecimal. Loans use the bank convention (annual rate
 * divided by 12, interest on the reducing balance); investments compound at the effective monthly rate of the annual return.
 */
public final class PlannerMath {
    private PlannerMath() {}

    private static final MathContext MC = new MathContext(24, RoundingMode.HALF_EVEN);
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100), TWELVE = BigDecimal.valueOf(12);
    static final int MAX_MONTHS = 1200;

    // ================================================================== loans

    public record LoanRun(int months, BigDecimal totalInterest, boolean paysOff) {}

    /** Months and interest to clear {@code outstanding} paying {@code emi} a month (interest = annual / 12 on the balance). */
    public static LoanRun loan(BigDecimal outstanding, BigDecimal annualRatePct, BigDecimal emi) {
        BigDecimal r = annualRatePct.divide(HUNDRED, MC).divide(TWELVE, MC);
        BigDecimal balance = outstanding, interest = BigDecimal.ZERO;
        int m = 0;
        while (balance.signum() > 0 && m < MAX_MONTHS) {
            BigDecimal i = balance.multiply(r, MC);
            if (emi.compareTo(i) <= 0) return new LoanRun(m, money(interest), false);   // the EMI does not even cover the interest
            interest = interest.add(i);
            balance = balance.add(i).subtract(emi);
            m++;
        }
        return new LoanRun(m, money(interest), balance.signum() <= 0);
    }

    public record Prepayment(LoanRun without, LoanRun with, BigDecimal interestSaved, int monthsSaved, BigDecimal investedInstead,
                             BigDecimal investGain, String better) {}

    /**
     * A one-time prepayment that keeps the EMI and shortens the loan, against investing the same amount for the loan's
     * remaining life at {@code investReturnPct} (taxed at {@code taxOnGainsPct}).
     */
    public static Prepayment prepay(BigDecimal outstanding, BigDecimal annualRatePct, BigDecimal emi, BigDecimal prepayment,
                                    BigDecimal investReturnPct, BigDecimal taxOnGainsPct) {
        LoanRun without = loan(outstanding, annualRatePct, emi);
        BigDecimal after = outstanding.subtract(prepayment).max(BigDecimal.ZERO);
        LoanRun with = loan(after, annualRatePct, emi);
        BigDecimal saved = without.totalInterest().subtract(with.totalInterest());
        int monthsSaved = without.months() - with.months();
        BigDecimal fv = prepayment.multiply(BigDecimal.ONE.add(GoalMath.monthlyRate(investReturnPct)).pow(without.months(), MC), MC);
        BigDecimal gain = fv.subtract(prepayment).multiply(BigDecimal.ONE.subtract(taxOnGainsPct.divide(HUNDRED, MC)), MC);
        // Investing also frees nothing during the loan; prepaying frees the EMI for the months saved. Compare like for like:
        // the EMIs no longer paid after the shortened loan, invested, are part of prepaying's benefit.
        BigDecimal freed = BigDecimal.ZERO;
        BigDecimal rate = GoalMath.monthlyRate(investReturnPct);
        for (int k = 0; k < monthsSaved; k++) freed = freed.multiply(BigDecimal.ONE.add(rate), MC).add(emi);
        BigDecimal freedGain = freed.subtract(emi.multiply(BigDecimal.valueOf(monthsSaved)));
        BigDecimal prepayBenefit = saved.add(freedGain.multiply(BigDecimal.ONE.subtract(taxOnGainsPct.divide(HUNDRED, MC)), MC));
        String better = !without.paysOff() ? "EMI_TOO_LOW" : prepayBenefit.compareTo(gain) >= 0 ? "PREPAY" : "INVEST";
        return new Prepayment(without, with, money(saved), monthsSaved, money(fv), money(gain), better);
    }

    // ================================================================== retirement

    public record Retirement(int yearsToRetire, int yearsInRetirement, BigDecimal monthlyExpenseAtRetirement, BigDecimal corpusNeeded,
                             BigDecimal projectedCorpus, BigDecimal shortfall, BigDecimal extraMonthlySip, BigDecimal lastsYears, boolean lastsForLife) {}

    public static Retirement retirement(int currentAge, int retireAge, int lifeExpectancy, BigDecimal monthlyExpenseToday, BigDecimal inflationPct,
                                        BigDecimal returnBeforePct, BigDecimal returnAfterPct, BigDecimal corpusToday, BigDecimal monthlySip) {
        int toRetire = Math.max(0, retireAge - currentAge), inRetirement = Math.max(0, lifeExpectancy - retireAge);
        BigDecimal infl = GoalMath.monthlyRate(inflationPct), before = GoalMath.monthlyRate(returnBeforePct), after = GoalMath.monthlyRate(returnAfterPct);
        int monthsToRetire = toRetire * 12, monthsIn = inRetirement * 12;
        BigDecimal expenseAtRetirement = monthlyExpenseToday.multiply(BigDecimal.ONE.add(infl).pow(monthsToRetire, MC), MC);
        // Corpus at retirement that pays an inflation-rising expense at the start of each month for the whole retirement.
        BigDecimal needed = BigDecimal.ZERO, expense = expenseAtRetirement, discount = BigDecimal.ONE;
        for (int k = 0; k < monthsIn; k++) {
            needed = needed.add(expense.multiply(discount, MC));
            expense = expense.multiply(BigDecimal.ONE.add(infl), MC);
            discount = discount.divide(BigDecimal.ONE.add(after), MC);
        }
        BigDecimal projected = corpusToday;
        for (int k = 0; k < monthsToRetire; k++) projected = projected.add(monthlySip).multiply(BigDecimal.ONE.add(before), MC);
        BigDecimal shortfall = needed.subtract(projected).max(BigDecimal.ZERO);
        BigDecimal extra = BigDecimal.ZERO;
        if (shortfall.signum() > 0 && monthsToRetire > 0) {
            BigDecimal perRupee = BigDecimal.ZERO;
            for (int k = 0; k < monthsToRetire; k++) perRupee = perRupee.add(BigDecimal.ONE).multiply(BigDecimal.ONE.add(before), MC);
            extra = shortfall.divide(perRupee, MC);
        }
        // How long the projected corpus lasts with those withdrawals.
        BigDecimal pot = projected;
        expense = expenseAtRetirement;
        int lasted = 0;
        while (lasted < MAX_MONTHS && pot.compareTo(expense) >= 0) {
            pot = pot.subtract(expense).multiply(BigDecimal.ONE.add(after), MC);
            expense = expense.multiply(BigDecimal.ONE.add(infl), MC);
            lasted++;
        }
        boolean forLife = lasted >= monthsIn;
        return new Retirement(toRetire, inRetirement, money(expenseAtRetirement), money(needed), money(projected), money(shortfall), money(extra),
                BigDecimal.valueOf(lasted).divide(TWELVE, 1, RoundingMode.HALF_EVEN), forLife);
    }

    // ================================================================== what if

    /** Value after a fall (or rise, if negative) of {@code fallPct}. */
    public static BigDecimal afterFall(BigDecimal value, BigDecimal fallPct) {
        return money(value.multiply(BigDecimal.ONE.subtract(fallPct.divide(HUNDRED, MC)), MC));
    }

    static BigDecimal money(BigDecimal v) { return v.setScale(2, RoundingMode.HALF_EVEN); }
}
