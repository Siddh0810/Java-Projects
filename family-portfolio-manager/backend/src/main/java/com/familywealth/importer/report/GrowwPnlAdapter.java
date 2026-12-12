package com.familywealth.importer.report;

import com.familywealth.importer.parse.*;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.familywealth.importer.parse.ImportField.*;
import static com.familywealth.importer.report.ReportValues.*;

/**
 * Groww "Stocks P&amp;L report" workbook, sheet "Trade Level". Groww lists matched FIFO lots, not
 * trades: each realised line pairs a buy lot with (part of) a sale, and each unrealised line is a lot
 * still held. Trades are rebuilt from the lots:
 * <ul>
 *   <li>purchases: lots with the same ISIN, buy date and buy price are one purchase;</li>
 *   <li>sales: lines with the same ISIN, sell date and sell price are one sale.</li>
 * </ul>
 * Corporate actions appear as lots Groww has already adjusted:
 * <ul>
 *   <li>split lots ("New shares credit from Split") carry the split-adjusted price on the original
 *       purchase date, so they merge into that purchase: quantity and cost are right, but the split
 *       itself is not recorded;</li>
 *   <li>bonus lots (price 0) become bonus-share credits on their credit date;</li>
 *   <li>demerger lots become purchases at the cost Groww apportioned, on the original purchase date.</li>
 * </ul>
 * The report holds no per-trade charges; the period's total charges become one account-level fee.
 * Sales before the report period are not in the file, so realised P&amp;L before it is not imported.
 */
@Component
public class GrowwPnlAdapter implements ReportAdapter {
    static final String SHEET = "Trade Level";
    /** Notes prefix of purchases standing in for demerger shares; the demerger review finds them by it. */
    public static final String DEMERGER_PLACEHOLDER_NOTE = "Shares received in a demerger";
    private static final Pattern PERIOD = Pattern.compile("from\\s+(\\d{2}-\\d{2}-\\d{4})\\s+to\\s+(\\d{2}-\\d{2}-\\d{4})", Pattern.CASE_INSENSITIVE);
    private static final String DATE = "dd-MM-yyyy";

    @Override public ImportPreset preset() { return ImportPreset.GROWW_PNL; }

    private enum Kind { NORMAL, BONUS, DEMERGER }

    private static final class Group {
        String isin, name, remark;
        LocalDate date;
        BigDecimal price, qty = BigDecimal.ZERO;
        /** Sum of Groww's exact lot values; null as soon as one lot has none. Groww rounds the displayed price, not the value. */
        BigDecimal value = BigDecimal.ZERO;
        Kind kind = Kind.NORMAL;
        boolean ipo, split, buyback;
        final List<String> sources = new ArrayList<>();
    }

    @Override
    public Result read(byte[] workbook, int maxRows) {
        List<String> sheets = ExcelGridReader.sheetNames(workbook);
        if (!sheets.contains(SHEET)) {
            throw new ImportParseException("NOT_THIS_REPORT", "This does not look like a Groww stocks P&L report: sheet '" + SHEET
                    + "' was not found (found: " + String.join(", ", sheets) + ")");
        }
        RawGrid grid = ExcelGridReader.read(workbook, SHEET, maxRows);
        List<String> notices = new ArrayList<>();
        LocalDate periodFrom = null, periodTo = null;
        for (List<String> r : grid.rows().subList(0, Math.min(10, grid.rows().size()))) {
            Matcher m = PERIOD.matcher(String.join(" ", r));
            if (m.find()) {
                periodFrom = date(m.group(1), DATE, "report title");
                periodTo = date(m.group(2), DATE, "report title");
            }
        }
        ReportTable realised = ReportTable.require(SHEET, grid, "realised trades", "Stock name", "ISIN", "Quantity", "Buy date", "Buy price", "Sell date", "Sell price");
        List<ReportTable> open = ReportTable.find(SHEET, grid, "Stock name", "ISIN", "Quantity", "Buy date", "Buy price", "Closing date");

        Map<String, Group> buys = new LinkedHashMap<>();
        Map<String, Group> sells = new LinkedHashMap<>();
        int splitLots = 0, demergerLots = 0, bonusLots = 0, lines = 0;
        List<ReportTable.Row> lots = new ArrayList<>(realised.rows());
        if (!open.isEmpty()) lots.addAll(open.getFirst().rows());
        Set<ReportTable.Row> realisedRows = Collections.newSetFromMap(new IdentityHashMap<>());
        realisedRows.addAll(realised.rows());

        for (ReportTable.Row r : lots) {
            String where = SHEET + " line " + r.line();
            lines++;
            String remark = Optional.ofNullable(r.get("Remark")).orElse("");
            String rl = remark.toLowerCase(Locale.ROOT);
            BigDecimal qty = num(r.get("Quantity"), where);
            BigDecimal buyPrice = num(r.get("Buy price"), where);
            LocalDate buyDate = date(r.get("Buy date"), DATE, where);

            Kind kind = rl.contains("bonus") || (buyPrice != null && buyPrice.signum() == 0) ? Kind.BONUS
                    : rl.contains("demerger") ? Kind.DEMERGER : Kind.NORMAL;
            if (kind == Kind.BONUS) bonusLots++;
            if (kind == Kind.DEMERGER) demergerLots++;
            if (rl.contains("split")) splitLots++;
            String bkey = r.get("ISIN") + "|" + buyDate + "|" + kind + "|" + (kind == Kind.BONUS ? "" : plain(buyPrice, 4));
            Group b = buys.computeIfAbsent(bkey, k -> {
                Group g = new Group();
                g.isin = r.get("ISIN");
                g.name = r.get("Stock name");
                g.date = buyDate;
                g.price = buyPrice;
                g.kind = kind;
                return g;
            });
            b.qty = b.qty.add(qty);
            BigDecimal buyValue = num(r.get("Buy value"), where);
            b.value = b.value == null || buyValue == null ? null : b.value.add(buyValue);
            b.ipo |= rl.contains("ipo");
            b.split |= rl.contains("split");
            b.sources.add(where);

            if (realisedRows.contains(r)) {
                LocalDate sellDate = date(r.get("Sell date"), DATE, where);
                BigDecimal sellPrice = num(r.get("Sell price"), where);
                String skey = r.get("ISIN") + "|" + sellDate + "|" + plain(sellPrice, 4);
                Group s = sells.computeIfAbsent(skey, k -> {
                    Group g = new Group();
                    g.isin = r.get("ISIN");
                    g.name = r.get("Stock name");
                    g.date = sellDate;
                    g.price = sellPrice;
                    return g;
                });
                s.qty = s.qty.add(qty);
                BigDecimal sellValue = num(r.get("Sell value"), where);
                s.value = s.value == null || sellValue == null ? null : s.value.add(sellValue);
                s.buyback |= rl.contains("buy back") || rl.contains("buyback");
                s.sources.add(where);
            }
        }

        List<TableExtractor.DataRow> rows = new ArrayList<>();
        for (Group g : buys.values()) {
            Map<String, String> row;
            if (g.kind == Kind.BONUS) {
                row = ReportAdapter.row(TYPE, "BONUS_SHARES", TRADE_DATE, g.date, ISIN, g.isin, INSTRUMENT_NAME, g.name,
                        QUANTITY, plain(g.qty, 8), EXTERNAL_REFERENCE, "GROWW:" + g.isin + ":" + g.date + ":BON",
                        NOTES, "Bonus shares credited (from Groww lots)");
            } else {
                String note = g.kind == Kind.DEMERGER ? DEMERGER_PLACEHOLDER_NOTE + "; cost and date as apportioned by Groww"
                        : g.split ? "Includes shares credited by a split; quantity and price are split-adjusted by Groww"
                        : g.ipo ? "IPO allotment" : null;
                row = ReportAdapter.row(TYPE, "BUY", TRADE_DATE, g.date, ISIN, g.isin, INSTRUMENT_NAME, g.name,
                        QUANTITY, plain(g.qty, 8), PRICE, plain(g.price, 8), GROSS_AMOUNT, amount(g),
                        EXTERNAL_REFERENCE, "GROWW:" + g.isin + ":" + g.date + ":B" + (g.kind == Kind.DEMERGER ? "D" : "") + ":" + plain(g.price, 4),
                        NOTES, note);
            }
            row.put(ReportAdapter.SOURCE, String.join("; ", g.sources));
            rows.add(new TableExtractor.DataRow(rows.size() + 1, row));
        }
        for (Group g : sells.values()) {
            Map<String, String> row = ReportAdapter.row(TYPE, "SELL", TRADE_DATE, g.date, ISIN, g.isin, INSTRUMENT_NAME, g.name,
                    QUANTITY, plain(g.qty, 8), PRICE, plain(g.price, 8), GROSS_AMOUNT, amount(g),
                    EXTERNAL_REFERENCE, "GROWW:" + g.isin + ":" + g.date + ":S:" + plain(g.price, 4),
                    NOTES, g.buyback ? "Shares accepted in a buyback" : null);
            row.put(ReportAdapter.SOURCE, String.join("; ", g.sources));
            rows.add(new TableExtractor.DataRow(rows.size() + 1, row));
        }

        // Period charges: only a total is given, so they are recorded once, as an account-level fee.
        Map<String, BigDecimal> charges = charges(grid);
        BigDecimal total = charges.remove("total");
        if (total != null && total.signum() > 0) {
            LocalDate on = periodTo != null ? periodTo : rows.stream().map(x -> LocalDate.parse(x.values().get(TRADE_DATE.templateHeader())))
                    .max(Comparator.naturalOrder()).orElse(LocalDate.now());
            StringBuilder detail = new StringBuilder("Groww charges for the report period");
            if (periodFrom != null) detail.append(" ").append(periodFrom).append(" to ").append(periodTo);
            detail.append(": ");
            charges.forEach((k, v) -> detail.append(k).append(" ").append(plain(v, 2)).append(", "));
            detail.setLength(detail.length() - 2);
            Map<String, String> row = ReportAdapter.row(TYPE, "FEES", TRADE_DATE, on, GROSS_AMOUNT, plain(total, 4),
                    EXTERNAL_REFERENCE, "GROWW:CHARGES:" + periodFrom + ":" + periodTo, NOTES, detail.toString());
            row.put(ReportAdapter.SOURCE, SHEET + " charges summary");
            rows.add(new TableExtractor.DataRow(rows.size() + 1, row));
            notices.add("Groww reports charges only as a period total (₹" + plain(total, 2) + "). They are imported as one account-level fee, "
                    + "so total P&L is right but individual purchases exclude brokerage and STT.");
        }

        notices.add(0, "Groww report" + (periodFrom != null ? " for " + periodFrom + " to " + periodTo : "") + ": " + lines
                + " lots rebuilt into " + buys.size() + " purchase(s) and " + sells.size() + " sale(s). Sales before the period are not in this file.");
        if (splitLots > 0) notices.add(splitLots + " lot(s) came from share splits. They are merged into the original purchases at Groww's split-adjusted "
                + "price: holdings and cost are correct, but the split date is not recorded, so values before the split are not exact.");
        if (demergerLots > 0) notices.add(demergerLots + " lot(s) came from demergers and are imported as purchases at the cost Groww apportioned, "
                + "dated with the original purchase.");
        if (bonusLots > 0) notices.add(bonusLots + " bonus lot(s) are imported as bonus-share credits (zero cost).");
        return new Result(new TableExtractor.Table(ReportAdapter.headers(), 1, rows, List.of()), notices);
    }

    /** Exact amount from Groww's lot values (cost = value, not qty × rounded price); blank if any lot lacked one. */
    private static String amount(Group g) {
        return g.value == null || g.value.signum() <= 0 ? null : plain(g.value, 4);
    }

    /** The "Charges" block of the summary: label → amount, including "total". */
    private static Map<String, BigDecimal> charges(RawGrid grid) {
        Map<String, BigDecimal> out = new LinkedHashMap<>();
        boolean in = false;
        for (int i = 0; i < Math.min(60, grid.rows().size()); i++) {
            List<String> r = grid.rows().get(i).stream().filter(s -> !s.isBlank()).toList();
            if (r.size() == 1 && r.getFirst().equalsIgnoreCase("Charges")) { in = true; continue; }
            if (!in) continue;
            if (r.size() != 2) break;
            BigDecimal v = num(r.get(1), SHEET + " charges");
            out.put(r.get(0).equalsIgnoreCase("Total") ? "total" : r.get(0), v);
            if (r.get(0).equalsIgnoreCase("Total")) break;
        }
        return out;
    }
}
