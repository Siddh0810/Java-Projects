package com.familywealth.importer.report;

import com.familywealth.importer.parse.ImportParseException;
import com.familywealth.importer.parse.TableExtractor;
import com.familywealth.marketdata.master.NseListParser;
import com.familywealth.transaction.domain.AssetType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.*;

/**
 * Adapters against made-up workbooks that copy each broker's layout (titles, blank lines, several
 * tables per sheet, totals). No real account data.
 */
class BrokerReportAdaptersTest {

    /** Writes rows at the given 1-based line numbers; null skips a cell. */
    static void put(Sheet s, int line, Object... cells) {
        Row r = s.createRow(line - 1);
        for (int c = 0; c < cells.length; c++) {
            Object v = cells[c];
            if (v == null) continue;
            if (v instanceof Number n) r.createCell(c).setCellValue(n.doubleValue());
            else r.createCell(c).setCellValue(v.toString());
        }
    }

    static byte[] bytes(XSSFWorkbook wb) throws IOException {
        try (wb; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            wb.write(out);
            return out.toByteArray();
        }
    }

    static Map<String, String> find(List<TableExtractor.DataRow> rows, String type, String isin) {
        return rows.stream().map(TableExtractor.DataRow::values)
                .filter(v -> type.equals(v.get("type")) && isin.equals(v.get("isin"))).findFirst().orElseThrow();
    }

    @Nested
    class Nuvama {
        static final Object[] HEAD = {null, "Isin", "Instrument", "FolioNumber", "TxnDate", "TxnType", "Action", "Quantity", "Price", "Brok",
                "STax_GSTOnBrokerage", "Stt", "StampDuty", "SebiFees", "TxnCharges", "TaxOnTxnCharges", "OtherCharges", "AssetType",
                "CumulativeQuantity", "NetCharges", "HoldingType", "DeleteFlag"};

        byte[] workbook() throws IOException {
            XSSFWorkbook wb = new XSSFWorkbook();
            Sheet sum = wb.createSheet("Summary");
            put(sum, 1, null, "Equity Overview & Historical");
            Sheet real = wb.createSheet("Detail Realised");
            put(real, 1, null, "Equity Overview & Historical");
            put(real, 22, null, null, "Period as on : ", "01-Apr-2026 to 30-Sep-2026");
            put(real, 24, null, null, null, null, null, null, "Calculation Method : ", null, "FIFO");
            put(real, 26, HEAD);
            put(real, 27, null, "Total", null, null, null, null, null, null, null, 30.0);
            put(real, 28, null, "INE000A01011", "Alpha Ltd", null, "15-Jul-26", "NSE", "Sell", 10, 120.5, 5.0, 0.9, 1.2, 0, 0.01, 0.3, 0, 0, "EQ", 0, 7.41, "-", "false");
            // part of a buy that is also in "Unrealised Details" (split across sheets)
            put(real, 29, null, "INE000A01011", "Alpha Ltd", null, "02-Mar-26", "BSE", "Buy", 10, 100, 2.0, 0.36, 1.0, 0.15, 0.002, 0.03, 0, 0, "EQ", 10, 3.54, "-", "false");
            put(real, 30, null, "INE000B01012", "Beta Ltd", null, "20-Jun-26", "IPO", "Buy", 30, 50, 0, 0, 0, 0, 0, 0, 0, 0, "EQ", 30, 0, "-", "false");
            put(real, 31, null, "INE000B01012", "Beta Ltd", null, "21-Jun-26", "BSE", "Sell", 30, 61, 4.0, 0.72, 2.0, 0, 0.01, 0.06, 0, 0, "EQ", 0, 6.79, "-", "false");
            put(real, 32, null, "INE000C01013", "Gamma Ltd", null, "01-May-26", "Split", "Buy", 5, 0, 0, 0, 0, 0, 0, 0, 0, 0, "EQ", 5, 0, "-", "false");
            put(real, 33, null, "INE000D01014", "Deleted Ltd", null, "01-May-26", "BSE", "Buy", 1, 10, 0, 0, 0, 0, 0, 0, 0, 0, "EQ", 1, 0, "-", "true");
            put(real, 35, null, "DISCLAIMER");
            Sheet unr = wb.createSheet("Unrealised Details");
            put(unr, 26, HEAD);
            put(unr, 27, null, "Total");
            put(unr, 28, null, "INE000A01011", "Alpha Ltd", null, "02-Mar-26", "BSE", "Buy", 30, 100, 6.0, 1.08, 3.0, 0.45, 0.006, 0.09, 0, 0, "EQ", 30, 10.63, "-", "false");
            put(unr, 29, null, "INE000A01011", "Alpha Ltd", null, "10-Aug-25", "Bonus", "Buy", 4, 0, 0, 0, 0, 0, 0, 0, 0, 0, "EQ", 44, 0, "-", "false");
            Sheet div = wb.createSheet("Dividend");
            put(div, 25, null, "Summary Dividends from 2026-04-01 to 2026-09-30");
            put(div, 27, null, "AssetName", "ProductName", "ScripName", "Isin", "Amount");
            put(div, 28, null, "Total", null, null, null, 44.0);
            put(div, 29, null, "Equity Related", "Listed Equity", "Alpha Ltd", "INE000A01011", 44.0);
            put(div, 43, null, "Detailed Dividends from 2026-04-01 to 2026-09-30");
            put(div, 45, null, "AssetName", "ProductName", "ScripName", "ISIN", "Date", "Quantity", "Amount");
            put(div, 46, null, "Total", null, null, null, null, null, 44.0);
            put(div, 47, null, "Equity Related", "Listed Equity", "Alpha Ltd", "INE000A01011", "2026-06-10", 44, 44.0);
            return bytes(wb);
        }

        @Test
        void rebuildsTradesChargesBonusAndDividends() throws IOException {
            ReportAdapter.Result r = new NuvamaPnlAdapter().read(workbook(), 1000);
            List<TableExtractor.DataRow> rows = r.table().rows();

            Map<String, String> buy = rows.stream().map(TableExtractor.DataRow::values)
                    .filter(v -> "BUY".equals(v.get("type")) && "2026-03-02".equals(v.get("trade_date"))).findFirst().orElseThrow();
            assertThat(buy.get("quantity")).isEqualTo("40");                       // 10 + 30 merged across sheets
            assertThat(buy.get("charges")).isEqualTo("9.568");                    // brok+GST+SEBI+txn: 2.392 + 7.176 (both parts)
            assertThat(buy.get("taxes")).isEqualTo("4.6");                        // STT+stamp (both parts)
            assertThat(buy.get("exchange")).isEqualTo("BSE");
            assertThat(buy.get("source")).contains("Detail Realised line 29").contains("Unrealised Details line 28");

            Map<String, String> sell = find(rows, "SELL", "INE000A01011");
            assertThat(sell.get("trade_date")).isEqualTo("2026-07-15");
            assertThat(sell.get("taxes")).isEqualTo("1.2");
            assertThat(find(rows, "BUY", "INE000B01012").get("notes")).isEqualTo("IPO allotment");
            Map<String, String> bonus = find(rows, "BONUS_SHARES", "INE000A01011");
            assertThat(bonus.get("quantity")).isEqualTo("4");
            assertThat(bonus.get("price")).isEmpty();
            Map<String, String> dividend = find(rows, "DIVIDEND", "INE000A01011");
            assertThat(dividend.get("gross_amount")).isEqualTo("44");
            assertThat(dividend.get("trade_date")).isEqualTo("2026-06-10");

            // not guessed: passed through for the user to map
            assertThat(rows).extracting(x -> x.values().get("type")).contains("Split Buy");
            // deleted rows are dropped
            assertThat(rows).noneMatch(x -> "INE000D01014".equals(x.values().get("isin")));
            assertThat(r.notices()).anyMatch(n -> n.contains("01-Apr-2026 to 30-Sep-2026") && n.contains("FIFO"))
                    .anyMatch(n -> n.contains("merged back"));
        }

        @Test
        void referencesAreStableAcrossReportsWithDifferentQuantities() throws IOException {
            ReportAdapter.Result r = new NuvamaPnlAdapter().read(workbook(), 1000);
            assertThat(find(r.table().rows(), "SELL", "INE000A01011").get("external_reference"))
                    .isEqualTo("NUVAMA:INE000A01011:2026-07-15:S:120.5");
        }

        @Test
        void rejectsOtherWorkbooks() throws IOException {
            XSSFWorkbook wb = new XSSFWorkbook();
            wb.createSheet("Trade Level");
            byte[] b = bytes(wb);
            assertThatThrownBy(() -> new NuvamaPnlAdapter().read(b, 1000))
                    .isInstanceOf(ImportParseException.class).hasMessageContaining("Nuvama");
        }
    }

    @Nested
    class Groww {
        byte[] workbook() throws IOException {
            XSSFWorkbook wb = new XSSFWorkbook();
            Sheet s = wb.createSheet("Trade Level");
            put(s, 1, "Name", "Test Person");
            put(s, 4, "P&L Statement for stocks from 01-04-2026 TO 30-09-2026");
            put(s, 6, "Summary");
            put(s, 12, "Charges");
            put(s, 13, "STT", 10.0);
            put(s, 14, "Brokerage", 20.5);
            put(s, 15, "Total", 30.5);
            put(s, 23, "Realised trades");
            put(s, 25, "Stock name", "ISIN", "Quantity", "Buy date", "Buy price", "Buy value", "Sell date", "Sell price", "Sell value", "Realised P&L", "Remark");
            // one purchase of 10 split by a 1:5 split: original lot + split lots, both at the adjusted price
            put(s, 26, "ALPHA LTD", "INE000A01011", 10, "10-01-2025", 20.0, 200, "05-05-2026", 30.0, 300, 100);
            put(s, 27, "ALPHA LTD", "INE000A01011", 40, "10-01-2025", 20.0, 800, "05-05-2026", 30.0, 1200, 400, "New shares credit from Split");
            put(s, 28, "BETA LTD", "INE000B01012", 2, "01-08-2025", 0.0, 0, "06-06-2026", 90.0, 180, 180, "New shares credit from Bonus");
            put(s, 29, "GAMMA LTD", "INE000C01013", 5, "02-02-2025", 12.5, 62.5, "07-07-2026", 40.0, 200, 137.5, "New shares credit from Demerger");
            put(s, 30, "DELTA LTD", "INE000D01014", 7, "03-04-2026", 100.0, 700, "04-04-2026", 110.0, 770, 70, "New shares credit from IPO");
            put(s, 31, "EPS LTD", "INE000E01015", 3, "03-04-2026", 100.0, 300, "09-09-2026", 120.0, 360, 60, "Buy back shares settled");
            put(s, 33, "Unrealised trades");
            put(s, 35, "Stock name", "ISIN", "Quantity", "Buy date", "Buy price", "Buy value", "Closing date", "Closing price", "Closing value", "Unrealised P&L", "Remark");
            put(s, 36, "BETA LTD", "INE000B01012", 2, "01-08-2025", 0.0, 0, "30-09-2026", 95.0, 190, 190, "New shares credit from Bonus");
            put(s, 37, "BETA LTD", "INE000B01012", 6, "01-03-2025", 80.0, 480, "30-09-2026", 95.0, 570, 90);
            put(s, 38, "EPS LTD", "INE000E01015", 5, "03-04-2026", 100.0, 500, "30-09-2026", 115.0, 575, 75);
            return bytes(wb);
        }

        @Test
        void rebuildsTradesFromLots() throws IOException {
            ReportAdapter.Result r = new GrowwPnlAdapter().read(workbook(), 1000);
            List<TableExtractor.DataRow> rows = r.table().rows();

            Map<String, String> alpha = find(rows, "BUY", "INE000A01011");
            assertThat(alpha.get("quantity")).isEqualTo("50");                    // original + split lots
            assertThat(alpha.get("price")).isEqualTo("20");
            assertThat(alpha.get("gross_amount")).isEqualTo("1000");               // Groww's exact lot values, not qty × rounded price
            assertThat(alpha.get("notes")).contains("split");
            assertThat(find(rows, "SELL", "INE000A01011").get("quantity")).isEqualTo("50");

            Map<String, String> bonus = find(rows, "BONUS_SHARES", "INE000B01012");
            assertThat(bonus.get("quantity")).isEqualTo("4");                     // realised + still-held bonus lots
            assertThat(bonus.get("trade_date")).isEqualTo("2025-08-01");
            assertThat(find(rows, "BUY", "INE000B01012").get("quantity")).isEqualTo("6");

            assertThat(find(rows, "BUY", "INE000C01013").get("notes")).contains("demerger");
            assertThat(find(rows, "BUY", "INE000D01014").get("notes")).isEqualTo("IPO allotment");
            assertThat(find(rows, "SELL", "INE000E01015").get("notes")).contains("buyback");
            assertThat(find(rows, "BUY", "INE000E01015").get("quantity")).isEqualTo("8"); // sold 3 + held 5, same purchase

            Map<String, String> fees = rows.stream().map(TableExtractor.DataRow::values).filter(v -> "FEES".equals(v.get("type"))).findFirst().orElseThrow();
            assertThat(fees.get("gross_amount")).isEqualTo("30.5");
            assertThat(fees.get("trade_date")).isEqualTo("2026-09-30");
            assertThat(fees.get("notes")).contains("STT 10").contains("Brokerage 20.5");

            assertThat(r.notices().getFirst()).contains("2026-04-01 to 2026-09-30");
            assertThat(r.notices()).anyMatch(n -> n.contains("share splits")).anyMatch(n -> n.contains("demergers"));
        }

        @Test
        void rejectsOtherWorkbooks() throws IOException {
            XSSFWorkbook wb = new XSSFWorkbook();
            wb.createSheet("Detail Realised");
            byte[] b = bytes(wb);
            assertThatThrownBy(() -> new GrowwPnlAdapter().read(b, 1000))
                    .isInstanceOf(ImportParseException.class).hasMessageContaining("Groww");
        }
    }

    @Test
    void parsesNseListingFiles() {
        String eq = "SYMBOL,NAME OF COMPANY, SERIES, DATE OF LISTING, PAID UP VALUE, MARKET LOT, ISIN NUMBER, FACE VALUE\n"
                + "ALPHA,Alpha Limited,EQ,06-OCT-2008,5,1,INE000A01011,5\n";
        String etf = "Symbol,Underlying Asset,SecurityName,DateofListing,MarketLot,ISINNumber,FaceValue,ETF Underlying,Underlying Key\n"
                + "GOLDX,Gold,ABCGOLDETF,08-Jan-02,1,INF000X01011,1,GOLD,Gold\n";
        assertThat(NseListParser.parse(eq, AssetType.STOCK)).singleElement()
                .extracting(NseListParser.Listing::symbol, NseListParser.Listing::name).containsExactly("ALPHA", "Alpha Limited");
        assertThat(NseListParser.parse(etf, AssetType.ETF)).singleElement()
                .extracting(NseListParser.Listing::isin, NseListParser.Listing::assetType).containsExactly("INF000X01011", AssetType.ETF);
    }
}
