package com.familywealth.importer.parse;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Strict parsing of imported cell values. A value that cannot be read unambiguously is an error,
 * never a silent default: an unreadable amount does not become 0 and an ambiguous date is not guessed.
 */
public final class ValueParsers {
    private ValueParsers() {}

    public static final class ValueException extends RuntimeException {
        private final String code;
        public ValueException(String code, String message) { super(message); this.code = code; }
        public String code() { return code; }
    }

    private static final Pattern NUMBER = Pattern.compile("^-?\\d+(\\.\\d+)?$");
    private static final Pattern EXCEL_SERIAL = Pattern.compile("^\\d{5}(\\.\\d+)?$");
    private static final LocalDate EXCEL_EPOCH = LocalDate.of(1899, 12, 30);

    public static boolean isBlank(String s) {
        if (s == null) return true;
        String t = s.strip();
        return t.isEmpty() || t.equals("-") || t.equals("--") || t.equalsIgnoreCase("n/a") || t.equalsIgnoreCase("na") || t.equalsIgnoreCase("null");
    }

    /**
     * Parses a decimal such as "1,23,456.78", "₹ 1,000", "Rs. 50", "(250.00)" (negative) or "12.5%".
     * Returns null for blank cells.
     */
    public static BigDecimal decimal(String raw) {
        if (isBlank(raw)) return null;
        String s = raw.strip();
        boolean negative = false;
        if (s.startsWith("(") && s.endsWith(")")) { negative = true; s = s.substring(1, s.length() - 1); }
        s = s.replace("₹", "").replaceAll("(?i)^(rs\\.?|inr|usd|\\$)\\s*", "").replaceAll("(?i)\\s*(inr|cr|dr)$", "");
        s = s.replace(",", "").replace(" ", "").replace(" ", "");
        if (s.endsWith("%")) s = s.substring(0, s.length() - 1);
        if (s.startsWith("+")) s = s.substring(1);
        if (!NUMBER.matcher(s).matches()) {
            try {
                BigDecimal sci = new BigDecimal(s);   // e.g. 1.5E3 from some exports
                return negative ? sci.negate() : sci;
            } catch (NumberFormatException e) {
                throw new ValueException("INVALID_NUMBER", "'" + raw.strip() + "' is not a number");
            }
        }
        BigDecimal v = new BigDecimal(s);
        return negative ? v.negate() : v;
    }

    private static final List<DateTimeFormatter> DAY_FIRST = List.of(
            f("dd-MM-uuuu"), f("dd/MM/uuuu"), f("dd.MM.uuuu"), f("d-M-uuuu"), f("d/M/uuuu"),
            f("dd-MMM-uuuu"), f("d-MMM-uuuu"), f("dd MMM uuuu"), f("d MMM uuuu"), f("dd-MMM-uu"), f("dd/MM/uu"),
            f("dd-MMMM-uuuu"), f("d MMMM uuuu"), f("MMM d, uuuu"), f("MMMM d, uuuu"));
    private static final List<DateTimeFormatter> MONTH_FIRST = List.of(f("MM/dd/uuuu"), f("M/d/uuuu"), f("MM-dd-uuuu"));
    private static final List<DateTimeFormatter> YEAR_FIRST = List.of(f("uuuu-MM-dd"), f("uuuu/MM/dd"), f("uuuu-M-d"), f("uuuuMMdd"));

    private static DateTimeFormatter f(String pattern) {
        return new DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(pattern)
                .toFormatter(Locale.ENGLISH).withResolverStyle(ResolverStyle.STRICT);
    }

    /**
     * Parses a date. With an explicit {@code pattern} only that pattern is accepted. Otherwise ISO,
     * day-first (Indian convention) and month-name formats are tried; a value that is only valid as
     * month-first (e.g. 01/13/2024) is rejected as ambiguous rather than guessed.
     */
    public static LocalDate date(String raw, String pattern) {
        if (isBlank(raw)) return null;
        String s = raw.strip();
        if (pattern != null && !pattern.isBlank()) {
            try {
                return LocalDate.parse(stripTime(s), f(pattern.replace("y", "u")));
            } catch (DateTimeParseException | IllegalArgumentException e) {
                throw new ValueException("INVALID_DATE", "'" + s + "' does not match the date format " + pattern);
            }
        }
        if (EXCEL_SERIAL.matcher(s).matches()) {
            double serial = Double.parseDouble(s);
            if (serial > 20000 && serial < 80000) return EXCEL_EPOCH.plusDays((long) Math.floor(serial));
        }
        if (s.length() > 10 && s.charAt(4) == '-' && (s.charAt(10) == 'T' || s.charAt(10) == ' ')) {
            try {
                return LocalDateTime.parse(s.replace(' ', 'T').replaceAll("(\\.\\d+)?(Z|[+-]\\d{2}:?\\d{2})?$", "")).toLocalDate();
            } catch (DateTimeParseException ignored) {
                // fall through to the date-only formats
            }
        }
        String d = stripTime(s);
        LocalDate v = tryAll(YEAR_FIRST, d);
        if (v != null) return v;
        v = tryAll(DAY_FIRST, d);
        if (v != null) return v;
        if (tryAll(MONTH_FIRST, d) != null) {
            throw new ValueException("AMBIGUOUS_DATE", "'" + s + "' looks like a month-first (US) date. Set the date format for this import, e.g. MM/dd/yyyy.");
        }
        throw new ValueException("INVALID_DATE", "'" + s + "' is not a recognised date");
    }

    private static String stripTime(String s) {
        int sp = s.indexOf(' ');
        if (sp > 7 && s.substring(sp + 1).matches("\\d{1,2}:\\d{2}(:\\d{2})?( ?[AaPp][Mm])?")) return s.substring(0, sp);
        return s;
    }

    private static LocalDate tryAll(List<DateTimeFormatter> formats, String s) {
        for (DateTimeFormatter fmt : formats) {
            try {
                LocalDate d = LocalDate.parse(s, fmt);
                if (d.getYear() < 1900 || d.getYear() > 2200) continue;
                return d;
            } catch (DateTimeParseException ignored) {
                // try the next format
            }
        }
        return null;
    }

    /** Trimmed text or null; collapses internal whitespace. */
    public static String text(String raw) {
        if (isBlank(raw)) return null;
        return raw.strip().replaceAll("\\s+", " ");
    }
}
