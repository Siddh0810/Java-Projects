package com.familywealth.importer.report;

import com.familywealth.importer.parse.ImportParseException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the text of a CAMS / KFintech Consolidated Account Statement (the "detailed" CAS emailed by the registrars):
 * for each folio and scheme, the dated transactions with amount, units, NAV and unit balance. It only restructures what
 * the statement says. Anything it cannot classify safely (reversals, segregated portfolios, unknown kinds) is left out and
 * listed in the notices, never guessed.
 */
public final class CasParser {
    private CasParser() {}

    public enum Kind { LUMP_SUM_PURCHASE, SIP_PURCHASE, PARTIAL_REDEMPTION, FULL_REDEMPTION, SWITCH_IN, SWITCH_OUT, IDCW_REINVESTMENT,
        IDCW_PAYOUT, STAMP_DUTY, CHARGES, TRANSFER_IN, TRANSFER_OUT }

    public record Txn(String folio, String scheme, String isin, LocalDate date, String description, Kind kind,
                      BigDecimal amount, BigDecimal units, BigDecimal nav, BigDecimal balance) {}

    public record SchemeSummary(String folio, String scheme, String isin, BigDecimal opening, BigDecimal closing, BigDecimal computed, int transactions) {
        public boolean balances() { return closing == null || computed.subtract(closing).abs().compareTo(new BigDecimal("0.002")) <= 0; }
    }

    public record Result(List<Txn> transactions, List<SchemeSummary> schemes, List<String> notices) {}

    private static final String NUM = "\\(?-?[\\d,]*\\d\\.\\d+\\)?";
    private static final Pattern DATE_START = Pattern.compile("^(\\d{2}-[A-Za-z]{3}-\\d{4})\\s+(.*)$");
    private static final Pattern FULL = Pattern.compile("^(.*?)\\s+(" + NUM + ")\\s+(" + NUM + ")\\s+(" + NUM + ")\\s+(" + NUM + ")\\s*$");
    private static final Pattern AMOUNT_ONLY = Pattern.compile("^(.*?)\\s+(" + NUM + ")\\s*$");
    private static final Pattern ISIN = Pattern.compile("ISIN\\s*:\\s*([A-Z]{2}[A-Z0-9]{9}[0-9])");
    private static final Pattern FOLIO = Pattern.compile("(?i)Folio\\s*No\\s*:\\s*([A-Za-z0-9/ ]+?)(?=\\s{2,}|\\s+(?:KYC|PAN|Nominee)|\\s*$)");
    private static final Pattern OPENING = Pattern.compile("(?i)Opening\\s+Unit\\s+Balance\\s*:\\s*(" + NUM + ")");
    private static final Pattern CLOSING = Pattern.compile("(?i)Closing\\s+Unit\\s+Balance\\s*:\\s*(" + NUM + ")");
    private static final DateTimeFormatter DATE = new java.time.format.DateTimeFormatterBuilder().parseCaseInsensitive()
            .appendPattern("dd-MMM-yyyy").toFormatter(Locale.ENGLISH);

    public static Result parse(String text) {
        if (text == null || text.isBlank()) {
            throw new ImportParseException("CAS_NO_TEXT", "No text could be read from this PDF. Download the CAS again from CAMS or KFintech (a scanned copy cannot be read).");
        }
        List<Txn> out = new ArrayList<>();
        List<SchemeSummary> schemes = new ArrayList<>();
        List<String> notices = new ArrayList<>();
        Map<String, Integer> skipped = new LinkedHashMap<>();
        String folio = null, scheme = null, isin = null;
        BigDecimal opening = null, running = BigDecimal.ZERO;
        int count = 0;
        boolean sawFolio = false;

        for (String raw : text.split("\\R")) {
            String line = raw.replace(' ', ' ').strip();
            if (line.isEmpty()) continue;
            Matcher f = FOLIO.matcher(line);
            if (f.find()) { folio = f.group(1).strip().replaceAll("\\s*/\\s*", "/"); sawFolio = true; continue; }
            Matcher i = ISIN.matcher(line);
            if (i.find()) {
                isin = i.group(1);
                scheme = schemeName(line.substring(0, i.start()));
                opening = null; running = BigDecimal.ZERO; count = 0;
                continue;
            }
            Matcher o = OPENING.matcher(line);
            if (o.find() && isin != null) { opening = num(o.group(1)); running = opening; continue; }
            Matcher c = CLOSING.matcher(line);
            if (c.find() && isin != null) {
                schemes.add(new SchemeSummary(folio, scheme, isin, opening, num(c.group(1)), running, count));
                continue;
            }
            Matcher d = DATE_START.matcher(line);
            if (!d.matches() || isin == null) continue;
            LocalDate date;
            try { date = LocalDate.parse(d.group(1), DATE); } catch (DateTimeParseException e) { continue; }
            String rest = d.group(2);
            Matcher full = FULL.matcher(rest);
            if (full.matches()) {
                String desc = clean(full.group(1));
                BigDecimal amount = num(full.group(2)), units = num(full.group(3)), nav = num(full.group(4)), balance = num(full.group(5));
                if (isReversal(desc)) {
                    // A reversed (bounced or rejected) transaction cancels the one it reverses: both are left out.
                    Txn undone = null;
                    for (int k2 = out.size() - 1; k2 >= 0 && undone == null; k2--) {
                        Txn t = out.get(k2);
                        if (Objects.equals(t.isin(), isin) && Objects.equals(t.folio(), folio) && t.units() != null
                                && t.units().compareTo(units.abs()) == 0 && t.kind() != Kind.STAMP_DUTY) undone = t;
                    }
                    if (undone != null) {
                        out.remove(undone);
                        running = running.add(units);
                        count--;
                        notices.add(scheme + " (folio " + folio + "): \"" + undone.description() + "\" on " + undone.date() + " was reversed on " + date
                                + ", so both are left out.");
                    } else {
                        skipped.merge(desc, 1, Integer::sum);
                    }
                    continue;
                }
                Kind k = classify(desc, units, balance);
                if (k == null) { skipped.merge(desc, 1, Integer::sum); continue; }
                running = running.add(units);
                count++;
                out.add(new Txn(folio, scheme, isin, date, desc, k, amount.abs(), units.abs(), nav, balance));
                continue;
            }
            Matcher one = AMOUNT_ONLY.matcher(rest);
            if (one.matches()) {
                String desc = clean(one.group(1));
                BigDecimal amount = num(one.group(2)).abs();
                String l = desc.toLowerCase(Locale.ROOT);
                Kind k = l.contains("stamp duty") ? Kind.STAMP_DUTY : l.contains("stt") ? Kind.CHARGES
                        : (l.contains("idcw") || l.contains("dividend")) && (l.contains("paid") || l.contains("payout")) ? Kind.IDCW_PAYOUT : null;
                if (k == null) { skipped.merge(desc, 1, Integer::sum); continue; }
                out.add(new Txn(folio, scheme, isin, date, desc, k, amount, null, null, null));
            }
        }
        if (!sawFolio && out.isEmpty()) {
            throw new ImportParseException("NOT_A_CAS", "This PDF does not look like a CAMS / KFintech Consolidated Account Statement (no folios or ISINs found).");
        }
        for (SchemeSummary s : schemes) {
            if (s.opening() != null && s.opening().signum() > 0) {
                notices.add(s.scheme() + " (folio " + s.folio() + ") starts this statement with " + s.opening().stripTrailingZeros().toPlainString()
                        + " units bought earlier: import an older statement too, or add those purchases, so the cost is right.");
            }
            if (!s.balances()) {
                notices.add(s.scheme() + " (folio " + s.folio() + "): the statement's closing balance is " + s.closing().stripTrailingZeros().toPlainString()
                        + " units but its transactions add up to " + s.computed().stripTrailingZeros().toPlainString() + ". Check the lines left out below.");
            }
        }
        skipped.forEach((desc, n) -> notices.add("Left out " + n + " line(s) \"" + desc + "\": not a kind the app can record safely. Add them by hand if needed."));
        return new Result(out, schemes, notices);
    }

    public static Kind classify(String desc, BigDecimal units, BigDecimal balance) {
        String l = desc.toLowerCase(Locale.ROOT);
        if (isReversal(desc) || l.contains("segregat")) return null;
        if (l.matches(".*\\bswitch[- ]?in\\b.*") || l.contains("switch in")) return Kind.SWITCH_IN;
        if (l.matches(".*\\bswitch[- ]?out\\b.*") || l.contains("switch out")) return Kind.SWITCH_OUT;
        if (l.contains("transfer in") || l.contains("transmission in") || l.contains("lateral shift in")) return Kind.TRANSFER_IN;
        if (l.contains("transfer out") || l.contains("transmission out") || l.contains("lateral shift out")) return Kind.TRANSFER_OUT;
        if (l.contains("redemption") || l.contains("redeem") || l.contains("withdrawal")) {
            return balance != null && balance.signum() == 0 ? Kind.FULL_REDEMPTION : Kind.PARTIAL_REDEMPTION;
        }
        if (l.contains("reinvest")) return Kind.IDCW_REINVESTMENT;
        if (units.signum() < 0) return null;                                 // an outflow of an unknown kind: never guess
        if (l.contains("systematic") || l.matches(".*\\bsip\\b.*")) return Kind.SIP_PURCHASE;
        if (l.contains("purchase") || l.contains("investment") || l.contains("nfo") || l.contains("allotment") || l.contains("buy")) return Kind.LUMP_SUM_PURCHASE;
        return null;
    }

    static boolean isReversal(String desc) {
        String l = desc.toLowerCase(Locale.ROOT);
        return l.contains("reversal") || l.contains("rejection") || l.contains("rejected") || l.contains("reversed");
    }

    static String schemeName(String before) {
        String s = before.strip().replaceAll("\\s*-\\s*$", "");
        s = s.replaceFirst("^[A-Z0-9]{2,12}-", "");                         // registrar's scheme code, e.g. "B205RG-"
        s = s.replaceAll("\\((?i:advisor|adv)[^)]*\\)", "").replaceAll("(?i)\\(non-demat\\)|\\(demat\\)", "");
        return s.replaceAll("\\s+", " ").strip();
    }

    private static String clean(String s) { return s.replace("*", "").replaceAll("\\s+", " ").strip(); }

    static BigDecimal num(String s) {
        String t = s.replace(",", "").strip();
        boolean neg = t.startsWith("(") && t.endsWith(")");
        if (neg) t = t.substring(1, t.length() - 1);
        BigDecimal v = new BigDecimal(t);
        return neg ? v.negate() : v;
    }
}
