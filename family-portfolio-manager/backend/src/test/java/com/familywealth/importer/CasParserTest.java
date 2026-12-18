package com.familywealth.importer;

import com.familywealth.common.exception.BusinessRuleException;
import com.familywealth.importer.parse.ImportParseException;
import com.familywealth.importer.report.CasParser;
import com.familywealth.importer.report.CasParser.Kind;
import com.familywealth.importer.report.CasPdfAdapter;
import com.familywealth.importer.report.ReportAdapter;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CasParserTest {

    @Test
    void readsEveryFolioSchemeAndKindOfTransaction() {
        var r = CasParser.parse(CasSamples.TEXT);
        assertThat(r.transactions()).extracting(CasParser.Txn::kind).containsExactly(
                Kind.SIP_PURCHASE, Kind.STAMP_DUTY, Kind.SIP_PURCHASE, Kind.STAMP_DUTY, Kind.PARTIAL_REDEMPTION,
                Kind.SWITCH_OUT, Kind.FULL_REDEMPTION,
                Kind.SWITCH_IN, Kind.IDCW_REINVESTMENT, Kind.IDCW_PAYOUT);
        var first = r.transactions().getFirst();
        assertThat(first.folio()).isEqualTo("1234567/89");
        assertThat(first.scheme()).isEqualTo("QA Flexi Cap Fund - Regular Growth");
        assertThat(first.isin()).isEqualTo("INF000QA0011");
        assertThat(first.date()).isEqualTo(LocalDate.of(2025, 5, 5));
        assertThat(first.amount()).isEqualByComparingTo("5000");
        assertThat(first.units()).isEqualByComparingTo("100");
        assertThat(first.nav()).isEqualByComparingTo("50");
        var redemption = r.transactions().get(4);
        assertThat(redemption.units()).isEqualByComparingTo("50");          // brackets read as an outflow, stored as a size
        assertThat(redemption.amount()).isEqualByComparingTo("2750");
        assertThat(r.transactions().get(5).nav()).isEqualByComparingTo("1010");   // thousands separators in the NAV
        assertThat(r.transactions().get(7).scheme()).isEqualTo("QA Hybrid Fund - Direct IDCW");
        assertThat(r.transactions().get(9).amount()).isEqualByComparingTo("50");
    }

    @Test
    void checksEachSchemeAgainstTheStatementsClosingUnits() {
        var r = CasParser.parse(CasSamples.TEXT);
        assertThat(r.schemes()).hasSize(3).allMatch(CasParser.SchemeSummary::balances);
        assertThat(r.schemes().get(0).computed()).isEqualByComparingTo("150");
        assertThat(r.schemes().get(1).computed()).isEqualByComparingTo("0");       // 10 carried in - 5 - 5; the purchase and its reversal both left out
        assertThat(r.schemes().get(2).computed()).isEqualByComparingTo("206");
    }

    @Test
    void leavesOutWhatItCannotRecordSafelyAndSaysSo() {
        var r = CasParser.parse(CasSamples.TEXT);
        assertThat(r.notices()).anyMatch(n -> n.contains("\"Purchase\" on 2025-07-01 was reversed on 2025-07-02, so both are left out"));
        assertThat(r.notices()).anyMatch(n -> n.contains("QA Liquid Fund") && n.contains("10 units bought earlier"));
        assertThat(r.transactions()).noneMatch(t -> t.description().contains("Reversal") || t.description().contains("Address")
                || t.date().equals(LocalDate.of(2025, 7, 1)));
        // A reversal with nothing to cancel is left out and reported.
        var lone = CasParser.parse(CasSamples.TEXT.replace("02-Jul-2025 Purchase - Reversal (20,000.00) (20.000)", "02-Jul-2025 Purchase - Reversal (9,000.00) (9.000)"));
        assertThat(lone.notices()).anyMatch(n -> n.contains("Left out 1 line(s) \"Purchase - Reversal\""));
        // A closing balance that does not add up is reported, not hidden.
        var off = CasParser.parse(CasSamples.TEXT.replace("Closing Unit Balance: 206.000", "Closing Unit Balance: 210.000"));
        assertThat(off.notices()).anyMatch(n -> n.contains("closing balance is 210") && n.contains("add up to 206"));
    }

    @Test
    void refusesWhatIsNotACas() {
        assertThatThrownBy(() -> CasParser.parse("")).isInstanceOf(ImportParseException.class).hasMessageContaining("No text");
        assertThatThrownBy(() -> CasParser.parse("Invoice 123\nTotal 5,000.00")).hasMessageContaining("does not look like");
    }

    @Test
    void unknownOutflowsAreNeverGuessed() {
        assertThat(CasParser.classify("Something new", new java.math.BigDecimal("-5"), null)).isNull();
        assertThat(CasParser.classify("Purchase - NFO", java.math.BigDecimal.ONE, null)).isEqualTo(Kind.LUMP_SUM_PURCHASE);
        assertThat(CasParser.classify("SIP Purchase Instalment 3/36", java.math.BigDecimal.ONE, null)).isEqualTo(Kind.SIP_PURCHASE);
        assertThat(CasParser.classify("Redemption - Rejected", new java.math.BigDecimal("-5"), null)).isNull();
    }

    @Test
    void opensTheProtectedPdfOnlyWithItsPasswordAndReadsTheSameRows() throws Exception {
        byte[] locked = CasSamples.pdf(CasSamples.TEXT, CasSamples.PASSWORD);
        assertThatThrownBy(() -> CasPdfAdapter.unlock(locked, null)).isInstanceOf(BusinessRuleException.class).hasMessageContaining("password-protected");
        assertThatThrownBy(() -> CasPdfAdapter.unlock(locked, "abcde1234f")).hasMessageContaining("did not open");
        byte[] open = CasPdfAdapter.unlock(locked, CasSamples.PASSWORD);
        var result = new CasPdfAdapter().read(open, 5000);
        List<Map<String, String>> rows = result.table().rows().stream().map(r -> r.values()).toList();
        assertThat(rows).hasSize(10);
        assertThat(rows.getFirst()).containsEntry("type", "SIP_PURCHASE").containsEntry("trade_date", "2025-05-05")
                .containsEntry("isin", "INF000QA0011").containsEntry("quantity", "100.000").containsEntry("gross_amount", "5000.00");
        assertThat(rows.getFirst().get("external_reference")).isEqualTo("CAS:1234567/89:INF000QA0011:2025-05-05:SIP_PURCHASE:100.000");
        assertThat(rows.getFirst().get(ReportAdapter.SOURCE)).contains("CAS folio 1234567/89");
        assertThat(result.notices()).anyMatch(n -> n.startsWith("Read 10 transaction(s) in 3 scheme(s); 3 of them add up"));
        assertThatThrownBy(() -> CasPdfAdapter.unlock("not a pdf".getBytes(), "x")).hasMessageContaining("could not be read");
    }

    @Test
    void aDecompressionBombIsRefusedQuicklyWithoutUnpackingIt() throws Exception {
        byte[] bomb = CasSamples.bomb(300_000_000L);
        assertThat(bomb.length).isLessThan(1_000_000);                       // a small file...
        long t0 = System.nanoTime();
        assertThatThrownBy(() -> CasPdfAdapter.unlock(bomb, null)).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("far larger inside than any statement");
        assertThat((System.nanoTime() - t0) / 1_000_000).as("ms").isLessThan(5000);
        assertThatThrownBy(() -> new CasPdfAdapter().read(bomb, 5000)).isInstanceOf(ImportParseException.class);
    }
}
