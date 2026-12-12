package com.familywealth.importer.parse;

import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.*;

class FileReadersTest {

    private static byte[] utf8(String s) { return s.getBytes(StandardCharsets.UTF_8); }

    @Test
    void csvHandlesQuotesEmbeddedDelimitersNewlinesAndBom() {
        String csv = "﻿symbol,notes,quantity\r\n"
                + "INFY,\"Bought, finally\",10\r\n"
                + "TCS,\"line one\nline \"\"two\"\"\",5\n"
                + "\n"
                + "HDFCBANK,,7";
        RawGrid g = CsvGridReader.read(utf8(csv), 1000);
        assertThat(g.rows()).hasSize(4);
        assertThat(g.rows().get(0)).containsExactly("symbol", "notes", "quantity");
        assertThat(g.rows().get(1)).containsExactly("INFY", "Bought, finally", "10");
        assertThat(g.rows().get(2)).containsExactly("TCS", "line one\nline \"two\"", "5");
        assertThat(g.rows().get(3)).containsExactly("HDFCBANK", "", "7");
        assertThat(g.lineNumbers()).containsExactly(1, 2, 3, 5);
    }

    @Test
    void csvDetectsSemicolonAndTabDelimiters() {
        assertThat(CsvGridReader.read(utf8("a;b;c\n1;2,5;3\n"), 10).rows().get(1)).containsExactly("1", "2,5", "3");
        assertThat(CsvGridReader.read(utf8("a\tb\n1\t2\n"), 10).rows().get(1)).containsExactly("1", "2");
    }

    @Test
    void csvFallsBackToWindows1252() {
        byte[] bytes = "name,amount\nCafé €,1\n".getBytes(Charset.forName("windows-1252"));
        assertThat(CsvGridReader.read(bytes, 10).rows().get(1).getFirst()).isEqualTo("Café €");
    }

    @Test
    void csvRejectsUnterminatedQuoteAndBinary() {
        assertThatThrownBy(() -> CsvGridReader.read(utf8("a,b\n\"oops,1\n"), 10))
                .isInstanceOf(ImportParseException.class).hasMessageContaining("never closed");
        assertThatThrownBy(() -> CsvGridReader.read(new byte[]{'a', 0, 'b'}, 10))
                .isInstanceOf(ImportParseException.class);
    }

    @Test
    void csvEnforcesRowLimit() {
        StringBuilder sb = new StringBuilder("a\n");
        for (int i = 0; i < 200; i++) sb.append(i).append('\n');
        assertThatThrownBy(() -> CsvGridReader.read(utf8(sb.toString()), 100))
                .isInstanceOf(ImportParseException.class).extracting(e -> ((ImportParseException) e).code()).isEqualTo("TOO_MANY_ROWS");
    }

    @Test
    void excelReadsDatesNumbersFormulasAndSkipsBlankRows() throws Exception {
        byte[] xlsx;
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet s = wb.createSheet("Trades");
            CellStyle dateStyle = wb.createCellStyle();
            dateStyle.setDataFormat(wb.getCreationHelper().createDataFormat().getFormat("dd-mm-yyyy"));
            Row h = s.createRow(0);
            h.createCell(0).setCellValue("trade_date");
            h.createCell(1).setCellValue("quantity");
            h.createCell(2).setCellValue("price");
            h.createCell(3).setCellValue("gross_amount");
            Row r = s.createRow(2);   // row 2 (line 3); line 2 left blank
            var c0 = r.createCell(0);
            c0.setCellValue(LocalDate.of(2024, 3, 15));
            c0.setCellStyle(dateStyle);
            r.createCell(1).setCellValue(12.5);
            r.createCell(2).setCellValue(1234.1);
            r.createCell(3).setCellFormula("B3*C3");
            wb.setForceFormulaRecalculation(true);
            wb.getCreationHelper().createFormulaEvaluator().evaluateAll();
            wb.createSheet("Notes");
            wb.write(out);
            xlsx = out.toByteArray();
        }
        assertThat(ExcelGridReader.sheetNames(xlsx)).containsExactly("Trades", "Notes");
        RawGrid g = ExcelGridReader.read(xlsx, null, 100);
        assertThat(g.rows()).hasSize(2);
        assertThat(g.lineNumbers()).containsExactly(1, 3);
        assertThat(g.rows().get(1)).containsExactly("2024-03-15", "12.5", "1234.1", "15426.25");
        assertThatThrownBy(() -> ExcelGridReader.read(xlsx, "Missing", 100)).isInstanceOf(ImportParseException.class);
    }

    @Test
    void tableExtractorSkipsPreambleAndReportsTotals() {
        RawGrid g = CsvGridReader.read(utf8("""
                Client ID,AB1234
                Statement,Tradebook
                symbol,isin,trade_date,exchange,trade_type,quantity,price,trade_id
                INFY,INE009A01021,2024-01-02,NSE,buy,10,1500.5,T1
                Total,,,,,10,,
                """), 100);
        TableExtractor.Table t = TableExtractor.extract(g, ImportPreset.ZERODHA_TRADEBOOK.fields());
        assertThat(t.headerLine()).isEqualTo(3);
        assertThat(t.rows()).hasSize(1);
        assertThat(t.skippedTotalLines()).containsExactly(5);
        assertThat(t.rows().getFirst().values()).containsEntry("symbol", "INFY").containsEntry("trade_id", "T1");

        Map<ImportField, String> m = TableExtractor.suggestMapping(t.headers(), ImportPreset.ZERODHA_TRADEBOOK.fields());
        assertThat(m).containsEntry(ImportField.SYMBOL, "symbol").containsEntry(ImportField.TYPE, "trade_type")
                .containsEntry(ImportField.EXTERNAL_REFERENCE, "trade_id").containsEntry(ImportField.TRADE_DATE, "trade_date")
                .containsEntry(ImportField.PRICE, "price");
    }

    @Test
    void mappingRecognisesBrokerHoldingsHeadings() {
        List<String> headers = List.of("Instrument", "Qty.", "Avg. cost", "LTP", "Cur. val", "P&L");
        Map<ImportField, String> m = TableExtractor.suggestMapping(headers, ImportField.HOLDINGS_TEMPLATE);
        assertThat(m).containsEntry(ImportField.SYMBOL, "Instrument").containsEntry(ImportField.QUANTITY, "Qty.")
                .containsEntry(ImportField.AVERAGE_COST, "Avg. cost").containsEntry(ImportField.MARKET_VALUE, "Cur. val");
    }

    @Test
    void duplicateHeadersAreMadeUnique() {
        RawGrid g = CsvGridReader.read(utf8("date,amount,amount\n2024-01-01,1,2\n"), 10);
        TableExtractor.Table t = TableExtractor.extract(g, ImportField.TRANSACTION_TEMPLATE);
        assertThat(t.headers()).containsExactly("date", "amount", "amount (2)");
    }
}
