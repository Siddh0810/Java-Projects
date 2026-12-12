package com.familywealth.reports;

import com.familywealth.reports.CapitalGainsRules.Term;
import com.familywealth.transaction.domain.AssetType;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static com.familywealth.reports.CapitalGainsRules.classify;
import static org.assertj.core.api.Assertions.assertThat;

class CapitalGainsRulesTest {
    static LocalDate d(String s) { return LocalDate.parse(s); }

    @Test
    void sharesBecomeLongTermOnlyAfterMoreThanTwelveMonths() {
        assertThat(classify(AssetType.STOCK, null, d("2024-01-10"), d("2025-01-10")).term()).isEqualTo(Term.SHORT_TERM);   // exactly 12 months
        assertThat(classify(AssetType.STOCK, null, d("2024-01-10"), d("2025-01-11")).term()).isEqualTo(Term.LONG_TERM);
    }

    @Test
    void sameDayTradesAreIntraday() {
        assertThat(classify(AssetType.STOCK, null, d("2025-03-03"), d("2025-03-03")).term()).isEqualTo(Term.INTRADAY);
    }

    @Test
    void grandfatheredSharesAreFlagged() {
        var c = classify(AssetType.STOCK, null, d("2017-06-01"), d("2025-06-01"));
        assertThat(c.term()).isEqualTo(Term.LONG_TERM);
        assertThat(c.flag()).contains("31 Jan 2018");
        assertThat(classify(AssetType.STOCK, null, d("2018-03-01"), d("2025-06-01")).flag()).isNull();
    }

    @Test
    void equityFundsFollowSharesAndDebtFundsFollowTheirRules() {
        assertThat(classify(AssetType.MUTUAL_FUND, "FLEXI_CAP", d("2024-01-01"), d("2025-02-01")).term()).isEqualTo(Term.LONG_TERM);
        // debt fund bought after 1 Apr 2023: always short term, however long it is held
        assertThat(classify(AssetType.MUTUAL_FUND, "DEBT", d("2023-04-01"), d("2026-06-01")).term()).isEqualTo(Term.SHORT_TERM);
        // debt fund bought before: 24 months for sales from 23 Jul 2024
        assertThat(classify(AssetType.MUTUAL_FUND, "LIQUID", d("2022-01-01"), d("2024-08-01")).term()).isEqualTo(Term.LONG_TERM);
        assertThat(classify(AssetType.MUTUAL_FUND, "LIQUID", d("2023-01-01"), d("2024-08-01")).term()).isEqualTo(Term.SHORT_TERM);
    }

    @Test
    void listedEtfsDependOnTheSaleDate() {
        // a gold ETF held 20 months: long term when sold after 23 Jul 2024 (12 months), short term before it (36 months)
        assertThat(classify(AssetType.ETF, null, d("2023-01-01"), d("2024-09-01")).term()).isEqualTo(Term.LONG_TERM);
        assertThat(classify(AssetType.ETF, null, d("2022-09-01"), d("2024-05-01")).term()).isEqualTo(Term.SHORT_TERM);
    }

    @Test
    void unknownOrHybridFundsAreFlaggedNotGuessed() {
        assertThat(classify(AssetType.MUTUAL_FUND, null, d("2023-01-01"), d("2025-01-01")).term()).isEqualTo(Term.UNCLASSIFIED);
        assertThat(classify(AssetType.MUTUAL_FUND, "HYBRID", d("2023-01-01"), d("2025-01-01")).flag()).contains("65%");
    }

    @Test
    void financialYears() {
        assertThat(CapitalGainsRules.financialYear(d("2026-03-31"))).isEqualTo("FY 2025-26");
        assertThat(CapitalGainsRules.financialYear(d("2026-04-01"))).isEqualTo("FY 2026-27");
        assertThat(CapitalGainsRules.fyStart("FY 2025-26")).isEqualTo(d("2025-04-01"));
    }
}
