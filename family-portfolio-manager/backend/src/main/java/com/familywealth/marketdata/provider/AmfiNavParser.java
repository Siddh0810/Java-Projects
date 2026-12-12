package com.familywealth.marketdata.provider;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.util.*;

/**
 * Parses AMFI's semicolon-separated NAV files. Columns are located from the header line
 * ("Scheme Code", ISIN columns, "Net Asset Value", "Date"), so the daily file and the history
 * report share one parser. Fund-house and category heading lines are skipped. Rows whose NAV is
 * "N.A." or not a positive number are skipped and counted, never turned into zero.
 */
public final class AmfiNavParser {
    private static final DateTimeFormatter DATE = new DateTimeFormatterBuilder().parseCaseInsensitive()
            .appendPattern("dd-MMM-yyyy").toFormatter(Locale.ENGLISH);

    private AmfiNavParser() {}

    public record Nav(String schemeCode, List<String> isins, String schemeName, BigDecimal nav, LocalDate date) {}

    public record Result(List<Nav> navs, int skippedRows) {}

    public static Result parse(String text) {
        int code = -1, name = -1, nav = -1, date = -1;
        List<Integer> isinCols = new ArrayList<>();
        int width = 0;
        List<Nav> out = new ArrayList<>();
        int skipped = 0;
        for (String rawLine : text.split("\\R")) {
            String line = rawLine.strip();
            if (line.isEmpty()) continue;
            String[] f = line.split(";", -1);
            if (code < 0) {
                if (line.contains("Scheme Code") && line.contains("Net Asset Value")) {
                    for (int i = 0; i < f.length; i++) {
                        String h = f[i].strip().toLowerCase(Locale.ROOT);
                        if (h.equals("scheme code")) code = i;
                        else if (h.equals("scheme name")) name = i;
                        else if (h.equals("net asset value")) nav = i;
                        else if (h.equals("date")) date = i;
                        else if (h.contains("isin")) isinCols.add(i);
                    }
                    width = f.length;
                    if (code < 0 || nav < 0 || date < 0) throw new ProviderException("UNEXPECTED_FORMAT", "AMFI file header is not in the expected format");
                }
                continue;
            }
            if (f.length < width || !f[code].strip().matches("\\d+")) continue;   // fund house / category headings
            BigDecimal value = PriceSanity.parse(f[nav]);
            LocalDate d;
            try {
                d = LocalDate.parse(f[date].strip(), DATE);
            } catch (DateTimeParseException e) {
                skipped++;
                continue;
            }
            if (value == null || value.signum() <= 0) {
                skipped++;
                continue;
            }
            List<String> isins = new ArrayList<>();
            for (int c : isinCols) {
                String isin = f[c].strip().toUpperCase(Locale.ROOT);
                if (isin.matches("[A-Z]{2}[A-Z0-9]{9}[0-9]")) isins.add(isin);
            }
            out.add(new Nav(f[code].strip(), isins, name >= 0 ? f[name].strip() : null, value, d));
        }
        if (code < 0) throw new ProviderException("UNEXPECTED_FORMAT", "AMFI response did not contain a NAV table");
        return new Result(out, skipped);
    }
}
