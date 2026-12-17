package com.familywealth.insights.lookthrough;

import com.familywealth.importer.parse.RawGrid;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Reads a fund's monthly portfolio disclosure (as published by the fund house, or a simple CSV) into lines of
 * name, ISIN, industry and weight. Fund houses lay these files out differently, so the header row and columns are
 * found by their titles ("Name of the Instrument", "ISIN", "Industry", "% to Net Assets", ...), not by position.
 */
public final class DisclosureParser {
    private DisclosureParser() {}

    public record Line(String isin, String name, String sector, BigDecimal weightPct) {}

    public record Parsed(List<Line> lines, BigDecimal totalWeight, List<String> warnings) {}

    public static final class DisclosureException extends RuntimeException {
        public final String code;
        public DisclosureException(String code, String message) { super(message); this.code = code; }
    }

    private static final Pattern NAME = Pattern.compile("(?i)(name|instrument|company|security|issuer|scrip|holding)");
    private static final Pattern NOT_NAME = Pattern.compile("(?i)(industry|sector|rating|isin|%|weight|quantity|value|yield|code)");
    private static final Pattern ISIN = Pattern.compile("(?i)\\bisin\\b");
    private static final Pattern SECTOR = Pattern.compile("(?i)(industry|sector|rating)");
    private static final Pattern WEIGHT = Pattern.compile("(?i)(%\\s*(to|of)\\s*(net|nav|aum|total|portfolio)|weight|% ?net assets|percentage|^%$|allocation)");
    private static final Pattern VALID_ISIN = Pattern.compile("^[A-Z]{2}[A-Z0-9]{9}[0-9]$");
    private static final Pattern TOTAL_ROW = Pattern.compile("(?i)^\\s*(sub[ -]?total|total|grand total|net assets|net receivables? ?/ ?\\(?payables?\\)?? total)\\b");
    private static final int HEADER_SEARCH_ROWS = 60;
    /** No single holding is more than the whole fund (allowing for leverage and rounding in odd files). */
    private static final BigDecimal MAX_WEIGHT = new BigDecimal("200");
    private static final BigDecimal MAX_TOTAL = new BigDecimal("1000");

    public static Parsed parse(RawGrid grid) {
        List<List<String>> rows = grid.rows();
        int header = -1, nameCol = -1, isinCol = -1, sectorCol = -1, weightCol = -1;
        for (int r = 0; r < Math.min(rows.size(), HEADER_SEARCH_ROWS) && header < 0; r++) {
            List<String> cells = rows.get(r);
            int n = -1, i = -1, s = -1, w = -1;
            for (int c = 0; c < cells.size(); c++) {
                String t = cells.get(c) == null ? "" : cells.get(c).strip();
                if (t.isEmpty()) continue;
                if (w < 0 && WEIGHT.matcher(t).find()) w = c;
                else if (i < 0 && ISIN.matcher(t).find()) i = c;
                else if (s < 0 && SECTOR.matcher(t).find()) s = c;
                else if (n < 0 && NAME.matcher(t).find() && !NOT_NAME.matcher(t).find()) n = c;
            }
            if (n >= 0 && w >= 0) { header = r; nameCol = n; isinCol = i; sectorCol = s; weightCol = w; }
        }
        if (header < 0) {
            throw new DisclosureException("DISCLOSURE_COLUMNS", "Could not find the columns. The file needs an instrument name column and a "
                    + "'% to net assets' (or 'weight') column; an ISIN column is strongly recommended.");
        }
        Map<String, Line> merged = new LinkedHashMap<>();
        List<BigDecimal> raw = new ArrayList<>();
        List<String[]> parsed = new ArrayList<>();
        for (int r = header + 1; r < rows.size(); r++) {
            List<String> cells = rows.get(r);
            String name = cell(cells, nameCol);
            BigDecimal w = number(cell(cells, weightCol));
            if (name.isEmpty() || w == null || TOTAL_ROW.matcher(name).find()) continue;
            if (w.abs().compareTo(MAX_WEIGHT) > 0) {
                throw new DisclosureException("DISCLOSURE_WEIGHT", "'" + truncate(name, 60) + "' has a weight of " + w.stripTrailingZeros().toPlainString()
                        + ", which is not a percentage of the fund. Check that the right column was read.");
            }
            String isin = cell(cells, isinCol).toUpperCase(Locale.ROOT).replace(" ", "");
            parsed.add(new String[]{VALID_ISIN.matcher(isin).matches() ? isin : null, name, emptyToNull(cell(cells, sectorCol))});
            raw.add(w);
        }
        if (parsed.isEmpty()) throw new DisclosureException("DISCLOSURE_EMPTY", "No holdings with a weight were found under the header row");
        // Some files give weights as fractions (0.0825) instead of percentages (8.25).
        BigDecimal sum = raw.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        boolean fractions = sum.compareTo(new BigDecimal("1.5")) <= 0 && raw.stream().allMatch(x -> x.abs().compareTo(BigDecimal.ONE) <= 0);
        for (int k = 0; k < parsed.size(); k++) {
            BigDecimal w = fractions ? raw.get(k).multiply(BigDecimal.valueOf(100)) : raw.get(k);
            String[] p = parsed.get(k);
            String key = p[0] != null ? p[0] : "NAME:" + normalizeName(p[1]);
            Line prev = merged.get(key);
            merged.put(key, prev == null ? new Line(p[0], p[1], p[2], w) : new Line(prev.isin(), prev.name(), prev.sector() != null ? prev.sector() : p[2], prev.weightPct().add(w)));
        }
        List<Line> lines = merged.values().stream()
                .map(l -> new Line(l.isin(), truncate(l.name(), 250), l.sector() == null ? null : truncate(l.sector(), 150), l.weightPct().setScale(4, RoundingMode.HALF_EVEN)))
                .sorted(Comparator.comparing(Line::weightPct).reversed()).toList();
        BigDecimal total = lines.stream().map(Line::weightPct).reduce(BigDecimal.ZERO, BigDecimal::add).setScale(4, RoundingMode.HALF_EVEN);
        if (total.abs().compareTo(MAX_TOTAL) > 0) {
            throw new DisclosureException("DISCLOSURE_WEIGHT", "The weights add up to " + total.stripTrailingZeros().toPlainString()
                    + "%, which cannot be one fund's portfolio. Check that the right column was read.");
        }
        List<String> warnings = new ArrayList<>();
        if (total.compareTo(new BigDecimal("90")) < 0 || total.compareTo(new BigDecimal("105")) > 0) {
            warnings.add("The weights add up to " + total.stripTrailingZeros().toPlainString() + "% rather than about 100%; check that the right sheet and column were read.");
        }
        long withoutIsin = lines.stream().filter(l -> l.isin() == null).count();
        if (withoutIsin > 0) warnings.add(withoutIsin + " line(s) have no ISIN, so they are matched by name (cash, deposits and some debt usually have none).");
        return new Parsed(lines, total, warnings);
    }

    /** "HDFC Bank Ltd." and "HDFC BANK LIMITED" are the same company. */
    public static String normalizeName(String name) {
        String n = name.toUpperCase(Locale.ROOT).replace("&", " AND ").replaceAll("[^A-Z0-9 ]", " ");
        n = (" " + n + " ").replaceAll(" (LIMITED|LTD|PVT|PRIVATE|THE|CO|CORPN|CORPORATION|INC) ", " ");
        return n.replaceAll("\\s+", " ").strip();
    }

    private static String cell(List<String> cells, int c) {
        return c < 0 || c >= cells.size() || cells.get(c) == null ? "" : cells.get(c).strip();
    }

    static BigDecimal number(String s) {
        if (s == null) return null;
        String t = s.replace("%", "").replace(",", "").replace("$", "").strip();
        if (t.isEmpty() || t.equals("-")) return null;
        boolean negative = t.startsWith("(") && t.endsWith(")");
        if (negative) t = t.substring(1, t.length() - 1);
        try {
            BigDecimal v = new BigDecimal(t);
            return negative ? v.negate() : v;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String emptyToNull(String s) { return s == null || s.isBlank() ? null : s; }

    private static String truncate(String s, int max) { return s.length() > max ? s.substring(0, max) : s; }
}
