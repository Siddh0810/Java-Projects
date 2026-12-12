package com.familywealth.importer.report;

import com.familywealth.importer.parse.ImportParseException;
import com.familywealth.importer.parse.RawGrid;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;

/** Strict value parsing for broker reports, whose date formats are fixed per broker. */
final class ReportValues {
    private ReportValues() {}

    static LocalDate date(String raw, String pattern, String where) {
        if (raw == null) throw new ImportParseException("MISSING_DATE", "Missing date at " + where);
        String s = raw.strip();
        try {
            if (s.matches("\\d{4}-\\d{2}-\\d{2}.*")) return LocalDate.parse(s.substring(0, 10));   // real Excel date cell
            DateTimeFormatter f = new DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(pattern).toFormatter(Locale.ENGLISH);
            return LocalDate.parse(s, f);
        } catch (DateTimeParseException e) {
            throw new ImportParseException("INVALID_DATE", "Unreadable date '" + s + "' at " + where + " (expected " + pattern + ")");
        }
    }

    /** Null for blanks; garbage is an error, never zero. */
    static BigDecimal num(String raw, String where) {
        if (raw == null || raw.isBlank() || raw.strip().equals("-")) return null;
        try {
            return new BigDecimal(raw.strip().replace(",", ""));
        } catch (NumberFormatException e) {
            throw new ImportParseException("INVALID_NUMBER", "Unreadable number '" + raw + "' at " + where);
        }
    }

    static BigDecimal sum(BigDecimal... values) {
        BigDecimal t = BigDecimal.ZERO;
        for (BigDecimal v : values) if (v != null) t = t.add(v);
        return t;
    }

    /** Plain string for a money/quantity value with spreadsheet float noise removed (e.g. 216.89999999999998 → 216.9). */
    static String plain(BigDecimal v, int scale) {
        if (v == null) return "";
        return v.setScale(scale, RoundingMode.HALF_EVEN).stripTrailingZeros().toPlainString();
    }

    /** The cell right of a label such as "Period as on :" anywhere in the first rows, or null. */
    static String labelled(RawGrid grid, String label) {
        for (int i = 0; i < Math.min(40, grid.rows().size()); i++) {
            List<String> r = grid.rows().get(i);
            for (int c = 0; c + 1 < r.size(); c++) {
                if (r.get(c).strip().toLowerCase(Locale.ROOT).startsWith(label.toLowerCase(Locale.ROOT))) {
                    for (int k = c + 1; k < r.size(); k++) if (!r.get(k).isBlank()) return r.get(k).strip();
                }
            }
        }
        return null;
    }
}
