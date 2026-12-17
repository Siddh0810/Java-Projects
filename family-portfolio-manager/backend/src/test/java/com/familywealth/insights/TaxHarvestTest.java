package com.familywealth.insights;

import com.familywealth.insights.tax.TaxHarvestMath;
import com.familywealth.insights.tax.TaxHarvestMath.*;
import com.familywealth.reports.CapitalGainsRules.Category;
import com.familywealth.reports.CapitalGainsRules.Term;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class TaxHarvestTest {
    static final LocalDate TODAY = LocalDate.of(2026, 12, 16);

    static Lot lot(String date, String qty, String cost) { return new Lot(LocalDate.parse(date), new BigDecimal(qty), new BigDecimal(cost)); }

    static HoldingInput stock(String price, Lot... lots) {
        BigDecimal qty = BigDecimal.ZERO, cost = BigDecimal.ZERO;
        for (Lot l : lots) { qty = qty.add(l.quantity()); cost = cost.add(l.costBase()); }
        return new HoldingInput(1L, "Alpha Ltd", Category.LISTED_EQUITY, true, new BigDecimal(price), true,
                new BigDecimal(price).multiply(qty), cost, List.of(lots));
    }

    @Test
    void fillsTheAllowanceWithWholeSharesOldestFirst() {
        // 1,000 shares bought at 100 two years ago; price 400 → 300 gain per share. 125000 / 300 = 416.67 → 416 shares.
        var r = TaxHarvestMath.harvest(List.of(), List.of(stock("400", lot("2024-06-01", "1000", "100000"))), TODAY);
        assertThat(r.exemptionLeft()).isEqualByComparingTo("125000");
        assertThat(r.suggestions()).hasSize(1);
        assertThat(r.suggestions().get(0).units()).isEqualByComparingTo("416");
        assertThat(r.suggestions().get(0).gain()).isEqualByComparingTo("124800");
        assertThat(r.harvestedGain()).isLessThanOrEqualTo(new BigDecimal("125000"));
        assertThat(r.taxAvoidedUpTo()).isEqualByComparingTo("15600");          // 12.5% of 124,800
        assertThat(r.longTermGainAvailable()).isEqualByComparingTo("300000");
    }

    @Test
    void stopsBeforeShortTermUnitsBecauseSalesAreOldestFirst() {
        var r = TaxHarvestMath.harvest(List.of(), List.of(stock("200",
                lot("2025-01-10", "100", "10000"),          // long term: gain 10,000
                lot("2026-10-01", "1000", "100000"))), TODAY);   // short term: must not be touched
        assertThat(r.suggestions().get(0).units()).isEqualByComparingTo("100");
        assertThat(r.suggestions().get(0).gain()).isEqualByComparingTo("10000");
    }

    @Test
    void gainsAlreadyTakenThisYearUseUpTheAllowance() {
        var taken = List.of(new Realized(Category.LISTED_EQUITY, Term.LONG_TERM, new BigDecimal("100000")),
                new Realized(Category.EQUITY_FUND, Term.LONG_TERM, new BigDecimal("30000")),
                new Realized(Category.LISTED_EQUITY, Term.SHORT_TERM, new BigDecimal("5000")));
        var r = TaxHarvestMath.harvest(taken, List.of(stock("400", lot("2024-06-01", "1000", "100000"))), TODAY);
        assertThat(r.realizedEquityLtcg()).isEqualByComparingTo("130000");
        assertThat(r.realizedEquityStcg()).isEqualByComparingTo("5000");
        assertThat(r.exemptionLeft()).isEqualByComparingTo("0");
        assertThat(r.suggestions()).isEmpty();
    }

    @Test
    void unitsBoughtBefore2018AreFlaggedNotSuggested() {
        var r = TaxHarvestMath.harvest(List.of(), List.of(stock("400", lot("2017-05-01", "50", "5000"), lot("2024-06-01", "100", "10000"))), TODAY);
        assertThat(r.suggestions()).isEmpty();
        assertThat(r.flags()).anyMatch(f -> f.contains("before 1 Feb 2018"));
    }

    @Test
    void fundUnitsAreSuggestedToThreeDecimals() {
        var fund = new HoldingInput(2L, "Index Fund", Category.EQUITY_FUND, true, new BigDecimal("150"), false,
                new BigDecimal("1500000"), new BigDecimal("500000"), List.of(lot("2023-01-01", "10000", "500000")));
        var r = TaxHarvestMath.harvest(List.of(), List.of(fund), TODAY);
        // gain per unit 100 → 1,250 units exactly
        assertThat(r.suggestions().get(0).units()).isEqualByComparingTo("1250");
        var odd = new HoldingInput(2L, "Index Fund", Category.EQUITY_FUND, true, new BigDecimal("150.75"), false,
                new BigDecimal("1507500"), new BigDecimal("500000"), List.of(lot("2023-01-01", "10000", "500000")));
        var r2 = TaxHarvestMath.harvest(List.of(), List.of(odd), TODAY);
        assertThat(r2.suggestions().get(0).units().scale()).isLessThanOrEqualTo(3);
        assertThat(r2.suggestions().get(0).gain()).isLessThanOrEqualTo(new BigDecimal("125000"));
    }

    @Test
    void debtFundsAreNotSuggestedButLossesAnywhereAreListed() {
        var debt = new HoldingInput(3L, "Debt Fund", Category.DEBT_FUND, false, new BigDecimal("10"), false,
                new BigDecimal("8000"), new BigDecimal("10000"), List.of(lot("2023-01-01", "800", "10000")));
        var loser = stock("50", lot("2026-09-01", "100", "8000"));
        var r = TaxHarvestMath.harvest(List.of(), List.of(debt, loser), TODAY);
        assertThat(r.suggestions()).isEmpty();
        assertThat(r.losses()).hasSize(2);
        assertThat(r.losses().get(0).loss()).isEqualByComparingTo("3000");     // 8000 - 5000, the bigger loss first
        assertThat(r.losses().get(0).firstLotTerm()).isEqualTo(Term.SHORT_TERM);
        assertThat(r.lossesAvailable()).isEqualByComparingTo("5000");
    }
}
