package com.familywealth.insights;

import com.familywealth.importer.parse.RawGrid;
import com.familywealth.insights.lookthrough.DisclosureParser;
import com.familywealth.insights.lookthrough.LookThroughMath;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LookThroughTest {

    static RawGrid grid(String... rows) {
        List<List<String>> r = new ArrayList<>();
        List<Integer> n = new ArrayList<>();
        for (int i = 0; i < rows.length; i++) { r.add(Arrays.asList(rows[i].split("\\|", -1))); n.add(i + 1); }
        return new RawGrid(r, n);
    }

    /** Laid out like a fund house's monthly portfolio: title rows, then the table, sub-totals and cash. */
    static final RawGrid FUND_HOUSE_FILE = grid(
            "Sample Mutual Fund||||",
            "Portfolio of Sample Flexi Cap Fund as on 30-Nov-2026||||",
            "Name of the Instrument|ISIN|Industry|Quantity|% to Net Assets",
            "Equity & Equity related||||",
            "HDFC Bank Ltd.|INE040A01034|Banks|1,23,456|9.85%",
            "ICICI Bank Limited|INE090A01021|Banks|98,765|7.10%",
            "Infosys Ltd|INE009A01021|IT - Software|55,000|6.05%",
            "Sub Total||||22.99%",
            "Reliance Industries Ltd|INE002A01018|Petroleum Products|40,000|5.01%",
            "TREPS / Reverse Repo|||-|2.00%",
            "Net Receivables / (Payables)|||-|(0.10)%",
            "Other equity (balance)|||-|70.00%",
            "Grand Total||||100.00%");

    @Test
    void readsAFundHouseLayoutSkippingTitlesAndTotals() {
        var p = DisclosureParser.parse(FUND_HOUSE_FILE);
        assertThat(p.lines()).extracting(DisclosureParser.Line::name).contains("HDFC Bank Ltd.", "Infosys Ltd", "TREPS / Reverse Repo")
                .doesNotContain("Sub Total", "Grand Total");
        var hdfc = p.lines().stream().filter(l -> l.name().startsWith("HDFC")).findFirst().orElseThrow();
        assertThat(hdfc.isin()).isEqualTo("INE040A01034");
        assertThat(hdfc.sector()).isEqualTo("Banks");
        assertThat(hdfc.weightPct()).isEqualByComparingTo("9.85");
        assertThat(p.lines().stream().filter(l -> l.name().startsWith("Net Rec")).findFirst().orElseThrow().weightPct()).isEqualByComparingTo("-0.10");
        assertThat(p.totalWeight()).isEqualByComparingTo("99.91");
        assertThat(p.warnings()).anyMatch(w -> w.contains("no ISIN"));
    }

    @Test
    void acceptsWeightsGivenAsFractionsAndASimpleCsv() {
        var p = DisclosureParser.parse(grid("name|isin|weight", "Alpha Ltd|INE111A01011|0.60", "Beta Ltd|INE222B01012|0.40"));
        assertThat(p.lines().get(0).weightPct()).isEqualByComparingTo("60");
        assertThat(p.totalWeight()).isEqualByComparingTo("100");
        assertThat(p.warnings()).isEmpty();
    }

    @Test
    void explainsWhenTheColumnsAreNotThere() {
        assertThatThrownBy(() -> DisclosureParser.parse(grid("Date|Amount", "2026-11-30|100")))
                .isInstanceOfSatisfying(DisclosureParser.DisclosureException.class, e -> assertThat(e.code).isEqualTo("DISCLOSURE_COLUMNS"));
        assertThatThrownBy(() -> DisclosureParser.parse(grid("Name|% to Net Assets", "Sub Total|100%")))
                .isInstanceOfSatisfying(DisclosureParser.DisclosureException.class, e -> assertThat(e.code).isEqualTo("DISCLOSURE_EMPTY"));
    }

    @Test
    void namesWithoutIsinMatchAcrossSpellings() {
        assertThat(DisclosureParser.normalizeName("HDFC Bank Ltd.")).isEqualTo(DisclosureParser.normalizeName("HDFC BANK LIMITED"));
        assertThat(DisclosureParser.normalizeName("Larsen & Toubro Ltd")).isEqualTo(DisclosureParser.normalizeName("LARSEN AND TOUBRO LIMITED"));
    }

    // ------------------------------------------------------------------ look-through

    static DisclosureParser.Line line(String isin, String name, String sector, String w) {
        return new DisclosureParser.Line(isin, name, sector, new BigDecimal(w));
    }

    @Test
    void addsDirectSharesAndSharesInsideFundsPerCompany() {
        var funds = Map.of(10L, List.of(line("INE040A01034", "HDFC Bank", "Banks", "10"), line("INE009A01021", "Infosys", "IT", "90")),
                11L, List.of(line("INE040A01034", "HDFC BANK LIMITED", "Banks", "50"), line(null, "Cash", null, "50")));
        var positions = List.of(
                new LookThroughMath.Position(1L, "HDFC Bank Ltd", "INE040A01034", "Banks", false, new BigDecimal("1000")),
                new LookThroughMath.Position(10L, "Fund A", null, null, true, new BigDecimal("10000")),
                new LookThroughMath.Position(11L, "Fund B", null, null, true, new BigDecimal("2000")),
                new LookThroughMath.Position(12L, "Fund C (no file)", null, null, true, new BigDecimal("500")));
        var r = LookThroughMath.exposure(positions, funds, Map.of(10L, "Fund A", 11L, "Fund B"));
        var hdfc = r.exposures().stream().filter(e -> "INE040A01034".equals(e.isin())).findFirst().orElseThrow();
        // 1000 direct + 10% of 10000 + 50% of 2000 = 3000
        assertThat(hdfc.value()).isEqualByComparingTo("3000");
        assertThat(hdfc.sources()).extracting(LookThroughMath.Source::via).containsExactlyInAnyOrder("Held directly", "Fund A", "Fund B");
        assertThat(r.exposures().get(0).name()).isEqualTo("Infosys");          // 9000, the biggest
        assertThat(r.lookedThroughValue()).isEqualByComparingTo("13000");
        assertThat(r.totalValue()).isEqualByComparingTo("13500");
        assertThat(r.notLookedThrough()).extracting(LookThroughMath.NotLookedThrough::name).containsExactly("Fund C (no file)");
        assertThat(r.sectors().stream().filter(s -> s.sector().equals("Banks")).findFirst().orElseThrow().value()).isEqualByComparingTo("3000");
    }

    @Test
    void overlapIsTheSumOfTheSmallerWeights() {
        var a = List.of(line("I1", "A", null, "40"), line("I2", "B", null, "35"), line("I3", "C", null, "25"));
        var b = List.of(line("I1", "A", null, "10"), line("I2", "B", null, "50"), line("I9", "Z", null, "40"));
        var o = LookThroughMath.overlap(a, b);
        assertThat(o.overlapPct()).isEqualByComparingTo("45");               // min(40,10) + min(35,50)
        assertThat(o.commonHoldings()).isEqualTo(2);
        assertThat(o.top().get(0).name()).isEqualTo("B");
        assertThat(LookThroughMath.overlap(a, a).overlapPct()).isEqualByComparingTo("100");
        assertThat(LookThroughMath.overlap(a, List.of()).overlapPct()).isEqualByComparingTo("0");
    }

    @Test
    void sharesHeldDirectlyTakeTheSectorAFundFileGivesAndCashLinesAreCash() {
        var direct = new LookThroughMath.Position(1L, "Infosys Ltd", "INE009A01021", null, false, new BigDecimal("150000"));
        var fund = new LookThroughMath.Position(2L, "Fund A", null, null, true, new BigDecimal("100000"));
        var lines = List.of(new DisclosureParser.Line("INE009A01021", "Infosys Limited", "IT - Software", new BigDecimal("20")),
                new DisclosureParser.Line(null, "TREPS", null, new BigDecimal("30")),
                new DisclosureParser.Line(null, "Unknown Co", null, new BigDecimal("50")));
        var r = LookThroughMath.exposure(List.of(direct, fund), Map.of(2L, lines), Map.of(2L, "Fund A"));
        Map<String, BigDecimal> sectors = new HashMap<>();
        r.sectors().forEach(s -> sectors.put(s.sector(), s.value()));
        assertThat(sectors.get("IT - Software")).isEqualByComparingTo("170000");     // all of Infosys, direct and through the fund
        assertThat(sectors.get("Cash and equivalents")).isEqualByComparingTo("30000");
        assertThat(sectors.get("Not classified")).isEqualByComparingTo("50000");
        assertThat(r.sectors().stream().map(LookThroughMath.SectorShare::value).reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo(r.lookedThroughValue());
    }

    @Test
    void weightsThatAreNotPercentagesAreRefusedWithAReason() {
        assertThatThrownBy(() -> DisclosureParser.parse(grid("Name|Weight", "Huge Co|1E10")))
                .isInstanceOf(DisclosureParser.DisclosureException.class).hasMessageContaining("not a percentage")
                .extracting(e -> ((DisclosureParser.DisclosureException) e).code).isEqualTo("DISCLOSURE_WEIGHT");
        String[] many = new String[21];
        many[0] = "Name|Weight";
        for (int i = 1; i <= 20; i++) many[i] = "Co " + i + "|150";
        assertThatThrownBy(() -> DisclosureParser.parse(grid(many))).hasMessageContaining("add up to 3000");
        assertThat(DisclosureParser.parse(grid("Name|Weight", "Levered Co|120", "Cash|(20)")).totalWeight()).isEqualByComparingTo("100");
    }
}
