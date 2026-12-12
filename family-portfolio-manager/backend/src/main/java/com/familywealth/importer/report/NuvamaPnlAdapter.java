package com.familywealth.importer.report;

import com.familywealth.importer.parse.*;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

import static com.familywealth.importer.parse.ImportField.*;
import static com.familywealth.importer.report.ReportValues.*;

/**
 * Nuvama (formerly Edelweiss) "Equity Overview &amp; Historical" P&amp;L workbook.
 * <ul>
 *   <li>"Detail Realised" and "Unrealised Details" list the actual trades (date, buy/sell, quantity,
 *       price and every charge). A buy that was partly sold appears in both sheets with its quantity
 *       and charges split; those parts are merged back into the one trade.</li>
 *   <li>"Dividend" (detailed table) gives dated dividend credits.</li>
 * </ul>
 * Brokerage, GST, exchange and SEBI fees become charges; STT and stamp duty become taxes, so cost
 * basis matches the broker's. Trade types the ledger cannot place automatically (anything other than
 * exchange trades, IPO allotments and bonus credits) are passed through for the user to map.
 */
@Component
public class NuvamaPnlAdapter implements ReportAdapter {
    static final String REALISED = "Detail Realised";
    static final String UNREALISED = "Unrealised Details";
    static final String DIVIDEND = "Dividend";
    private static final String[] TRADE_COLUMNS = {"Isin", "TxnDate", "TxnType", "Action", "Quantity", "Price"};

    @Override public ImportPreset preset() { return ImportPreset.NUVAMA_PNL; }

    /** One trade, possibly assembled from several report lines. */
    private static final class Trade {
        String isin, name, txnType, action;
        LocalDate date;
        BigDecimal price, qty = BigDecimal.ZERO, charges = BigDecimal.ZERO, taxes = BigDecimal.ZERO;
        final List<String> sources = new ArrayList<>();
    }

    @Override
    public Result read(byte[] workbook, int maxRows) {
        List<String> sheets = ExcelGridReader.sheetNames(workbook);
        if (!sheets.contains(REALISED) && !sheets.contains(UNREALISED)) {
            throw new ImportParseException("NOT_THIS_REPORT", "This does not look like a Nuvama P&L report: sheets '" + REALISED
                    + "' / '" + UNREALISED + "' were not found (found: " + String.join(", ", sheets) + ")");
        }
        List<String> notices = new ArrayList<>();
        Map<String, Trade> trades = new LinkedHashMap<>();
        int sourceLines = 0;
        for (String sheet : List.of(REALISED, UNREALISED)) {
            if (!sheets.contains(sheet)) continue;
            RawGrid grid = ExcelGridReader.read(workbook, sheet, maxRows);
            if (sheet.equals(REALISED)) {
                String period = labelled(grid, "Period as on");
                String method = labelled(grid, "Calculation Method");
                if (period != null) notices.add("Nuvama report for " + period + (method != null ? " (" + method + ")" : "") + ".");
            }
            for (ReportTable.Row r : ReportTable.require(sheet, grid, "trades", TRADE_COLUMNS).rows()) {
                String where = sheet + " line " + r.line();
                if ("true".equalsIgnoreCase(r.get("DeleteFlag"))) continue;
                sourceLines++;
                Trade t = new Trade();
                t.isin = r.get("Isin");
                t.name = r.get("Instrument");
                t.txnType = Optional.ofNullable(r.get("TxnType")).orElse("");
                t.action = Optional.ofNullable(r.get("Action")).orElse("");
                t.date = date(r.get("TxnDate"), "dd-MMM-yy", where);
                t.price = num(r.get("Price"), where);
                String asset = r.get("AssetType");
                if (asset != null && !asset.equalsIgnoreCase("EQ")) t.txnType = t.txnType + " (" + asset + ")";
                String key = String.join("|", String.valueOf(t.isin), t.date.toString(), t.action.toUpperCase(Locale.ROOT),
                        t.txnType.toUpperCase(Locale.ROOT), t.price == null ? "" : t.price.stripTrailingZeros().toPlainString());
                Trade merged = trades.computeIfAbsent(key, k -> t);
                merged.qty = merged.qty.add(Optional.ofNullable(num(r.get("Quantity"), where)).orElse(BigDecimal.ZERO));
                merged.charges = merged.charges.add(sum(num(r.get("Brok"), where), num(r.get("STax_GSTOnBrokerage"), where),
                        num(r.get("SebiFees"), where), num(r.get("TxnCharges"), where), num(r.get("TaxOnTxnCharges"), where),
                        num(r.get("OtherCharges"), where)));
                merged.taxes = merged.taxes.add(sum(num(r.get("Stt"), where), num(r.get("StampDuty"), where)));
                merged.sources.add(where);
            }
        }
        List<TableExtractor.DataRow> rows = new ArrayList<>();
        int merged = 0;
        for (Trade t : trades.values()) {
            if (t.sources.size() > 1) merged++;
            rows.add(new TableExtractor.DataRow(rows.size() + 1, tradeRow(t)));
        }
        if (merged > 0) notices.add(merged + " trade(s) appeared split between the realised and unrealised sheets and were merged back into one trade each.");
        notices.add(sourceLines + " trade lines read; brokerage, GST and exchange/SEBI fees are recorded as charges, STT and stamp duty as taxes.");

        if (sheets.contains(DIVIDEND)) {
            RawGrid grid = ExcelGridReader.read(workbook, DIVIDEND, maxRows);
            List<ReportTable> tables = ReportTable.find(DIVIDEND, grid, "ISIN", "Date", "Amount");
            if (tables.isEmpty()) {
                notices.add("The Dividend sheet has no dated dividend table; dividends were not imported.");
            } else {
                int n = 0;
                for (ReportTable.Row r : tables.getFirst().rows()) {
                    String where = DIVIDEND + " line " + r.line();
                    LocalDate d = date(r.get("Date"), "yyyy-MM-dd", where);
                    String isin = r.get("ISIN");
                    BigDecimal qty = num(r.get("Quantity"), where);
                    rows.add(new TableExtractor.DataRow(rows.size() + 1, ReportAdapter.row(
                            TYPE, "DIVIDEND", TRADE_DATE, d, ISIN, isin, INSTRUMENT_NAME, r.get("ScripName"),
                            GROSS_AMOUNT, plain(num(r.get("Amount"), where), 4),
                            EXTERNAL_REFERENCE, "NUVAMA:DIV:" + isin + ":" + d,
                            NOTES, qty == null ? "Dividend" : "Dividend on " + plain(qty, 8) + " shares")));
                    rows.getLast().values().put(SOURCE, where);
                    n++;
                }
                notices.add(n + " dividend credit(s) read from the Dividend sheet (amounts as credited; TDS is not shown in this report).");
            }
        }
        return new Result(new TableExtractor.Table(ReportAdapter.headers(), 1, rows, List.of()), notices);
    }

    private static Map<String, String> tradeRow(Trade t) {
        String type;
        String exchange = null;
        String note = null;
        String tt = t.txnType.toUpperCase(Locale.ROOT);
        boolean buy = t.action.equalsIgnoreCase("Buy");
        boolean sell = t.action.equalsIgnoreCase("Sell");
        if ((tt.equals("BSE") || tt.equals("NSE")) && (buy || sell)) {
            type = buy ? "BUY" : "SELL";
            exchange = tt;
        } else if (tt.equals("IPO") && buy) {
            type = "BUY";
            note = "IPO allotment";
        } else if (tt.equals("BONUS") && buy) {
            type = "BONUS_SHARES";
            note = "Bonus shares credited";
        } else if (tt.contains("BUYBACK") && sell) {
            type = "SELL";
            note = "Shares tendered in buyback";
        } else {
            // e.g. "Split Buy", "Demerger Buy": not guessed; the user maps it once with Fix.
            type = t.txnType + " " + t.action;
            if (tt.contains("NSDL") || tt.contains("CDSL") || tt.contains("OFF")) {
                note = "Depository (off-market) " + (buy ? "credit" : "debit") + ". The report does not say where the shares came from"
                        + (buy ? " or what they cost: record it yourself (e.g. as a purchase at the original cost), then re-check this import." : ".");
            }
        }
        // A zero price outside bonus credits means "no cost given", not a cost of zero.
        boolean noCost = t.price != null && t.price.signum() == 0 && !tt.equals("BONUS");
        String ref = "NUVAMA:" + t.isin + ":" + t.date + ":" + t.action.toUpperCase(Locale.ROOT).charAt(0)
                + (tt.equals("BSE") || tt.equals("NSE") ? "" : ":" + tt) + ":" + plain(t.price, 4);
        boolean bonus = type.equals("BONUS_SHARES");
        Map<String, String> row = ReportAdapter.row(
                TYPE, type, TRADE_DATE, t.date, ISIN, t.isin, INSTRUMENT_NAME, t.name, EXCHANGE, exchange,
                QUANTITY, plain(t.qty, 8), PRICE, bonus || noCost ? null : plain(t.price, 8),
                CHARGES, t.charges.signum() == 0 ? null : plain(t.charges, 4), TAXES, t.taxes.signum() == 0 ? null : plain(t.taxes, 4),
                EXTERNAL_REFERENCE, ref.length() > 100 ? ref.substring(0, 100) : ref, NOTES, note);
        row.put(ReportAdapter.SOURCE, String.join("; ", t.sources));
        return row;
    }
}
