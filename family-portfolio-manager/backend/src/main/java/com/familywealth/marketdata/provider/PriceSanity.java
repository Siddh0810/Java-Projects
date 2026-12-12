package com.familywealth.marketdata.provider;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Rejects values that cannot be real prices. A rejected value is reported, never stored as zero. */
public final class PriceSanity {
    private static final LocalDate EARLIEST = LocalDate.of(1990, 1, 1);

    private PriceSanity() {}

    public static String problem(BigDecimal price, LocalDate date, LocalDate today) {
        if (price == null) return "no price";
        if (price.signum() <= 0) return "price " + price.toPlainString() + " is not positive";
        if (price.compareTo(new BigDecimal("1000000000")) > 0) return "price " + price.toPlainString() + " is implausibly large";
        if (date == null) return "no date";
        if (date.isAfter(today.plusDays(1))) return "date " + date + " is in the future";
        if (date.isBefore(EARLIEST)) return "date " + date + " is too old";
        return null;
    }

    /** Parses "123.45"; returns null for "N.A.", "NA", "-", blanks and anything non-numeric. */
    public static BigDecimal parse(String raw) {
        if (raw == null) return null;
        String s = raw.strip().replace(",", "");
        if (s.isEmpty()) return null;
        try {
            return new BigDecimal(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
