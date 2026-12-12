package com.familywealth.marketdata.provider;

import com.familywealth.importer.parse.CsvGridReader;
import com.familywealth.importer.parse.RawGrid;
import com.familywealth.instrument.Instrument;
import com.familywealth.marketdata.DataQuality;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.zip.ZipInputStream;

/**
 * NSE's daily "bhavcopy": closing prices of every security traded on NSE that day, published as a
 * public file (no key). Since July 2024 NSE uses the UDiFF format; older days use the legacy file.
 * Securities are matched by ISIN, then by symbol. A day without a file (holiday) is skipped; a
 * security missing from a day's file gets no price that day, never a zero.
 */
public class NseBhavcopyProvider implements MarketDataProvider {
    public static final String CODE = "NSE_BHAVCOPY";
    private static final String BASE = "https://nsearchives.nseindia.com/content";
    private static final List<String> SERIES_PREFERENCE = List.of("EQ", "BE", "BZ", "SM", "ST", "GB");
    private static final LocalDate UDIFF_FROM = LocalDate.of(2024, 7, 8);
    private static final DateTimeFormatter LEGACY_MON = DateTimeFormatter.ofPattern("MMM", Locale.ENGLISH);

    private final boolean enabled;
    private final HttpFetcher http;
    private final Clock clock;
    private final long pauseMillis;

    public NseBhavcopyProvider(boolean enabled, HttpFetcher http, Clock clock, long pauseMillis) {
        this.enabled = enabled;
        this.http = http;
        this.clock = clock;
        this.pauseMillis = pauseMillis;
    }

    @Override public String code() { return CODE; }

    @Override
    public ProviderStatus status() {
        return new ProviderStatus(CODE, "NSE daily closing prices", "Stocks, ETFs and bonds listed on NSE (closing prices, history)", enabled, true, List.of(),
                enabled ? "Public end-of-day files from NSE, no key needed. Available after the day's close (usually by 6 pm)."
                        : "Disabled by NSE_BHAVCOPY_ENABLED=false");
    }

    @Override
    public boolean supports(Instrument i) {
        return !i.getAssetType().isMutualFund() && "NSE".equals(i.getExchange()) && (i.getIsin() != null || i.getSymbol() != null);
    }

    /** One day's closing prices: by ISIN and by symbol. */
    record Day(LocalDate date, Map<String, BigDecimal> byIsin, Map<String, BigDecimal> bySymbol) {}

    @Override
    public List<ProviderPrice> latest(Collection<Instrument> instruments) {
        if (instruments.isEmpty()) return List.of();
        LocalDate d = LocalDate.now(clock);
        for (int tries = 0; tries < 10; tries++, d = d.minusDays(1)) {
            if (weekend(d)) continue;
            Optional<Day> day = fetch(d);
            if (day.isPresent()) return match(day.get(), instruments);
        }
        throw new ProviderException("NOT_FOUND", "No NSE closing-price file was found for the last ten days");
    }

    @Override
    public List<ProviderPrice> history(Instrument instrument, LocalDate from, LocalDate to) {
        return historyBatch(List.of(instrument), from, to);
    }

    @Override
    public List<ProviderPrice> historyBatch(Collection<Instrument> instruments, LocalDate from, LocalDate to) {
        List<ProviderPrice> out = new ArrayList<>();
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
            if (weekend(d)) continue;
            fetch(d).ifPresent(day -> out.addAll(match(day, instruments)));
            pause();
        }
        return out;
    }

    private static List<ProviderPrice> match(Day day, Collection<Instrument> instruments) {
        List<ProviderPrice> out = new ArrayList<>();
        for (Instrument i : instruments) {
            BigDecimal close = i.getIsin() != null ? day.byIsin().get(i.getIsin().toUpperCase(Locale.ROOT)) : null;
            if (close == null && i.getSymbol() != null) close = day.bySymbol().get(i.getSymbol().toUpperCase(Locale.ROOT));
            if (close == null || close.signum() <= 0) continue;
            out.add(new ProviderPrice(i.getId(), day.date(), close, "INR", "CLOSE", DataQuality.END_OF_DAY, null));
        }
        return out;
    }

    /** The day's file, trying the current format then the legacy one; empty when neither exists (holiday). */
    Optional<Day> fetch(LocalDate d) {
        String udiff = BASE + "/cm/BhavCopy_NSE_CM_0_0_0_" + d.format(DateTimeFormatter.BASIC_ISO_DATE) + "_F_0000.csv.zip";
        String legacy = BASE + "/historical/EQUITIES/" + d.getYear() + "/" + d.format(LEGACY_MON).toUpperCase(Locale.ROOT) + "/cm"
                + String.format("%02d", d.getDayOfMonth()) + d.format(LEGACY_MON).toUpperCase(Locale.ROOT) + d.getYear() + "bhav.csv.zip";
        // NSE switched to the UDiFF file in July 2024: ask for the likely format first to halve requests.
        List<String> order = d.isBefore(UDIFF_FROM) ? List.of(legacy, udiff) : List.of(udiff, legacy);
        for (String url : order) {
            byte[] zip;
            try {
                zip = http.getBytes(url);
            } catch (ProviderException e) {
                if ("NOT_FOUND".equals(e.code())) continue;
                throw e;
            }
            return Optional.of(parse(d, unzip(zip)));
        }
        return Optional.empty();
    }

    static Day parse(LocalDate date, String csv) {
        RawGrid g = CsvGridReader.read(csv.getBytes(java.nio.charset.StandardCharsets.UTF_8), 100_000);
        if (g.rows().isEmpty()) throw new ProviderException("UNEXPECTED_FORMAT", "Empty NSE closing-price file for " + date);
        List<String> h = g.rows().getFirst().stream().map(s -> s.strip().toUpperCase(Locale.ROOT)).toList();
        int isin = first(h, "ISIN");
        int sym = first(h, "TCKRSYMB", "SYMBOL");
        int series = first(h, "SCTYSRS", "SERIES");
        int close = first(h, "CLSPRIC", "CLOSE");
        if (isin < 0 || sym < 0 || close < 0) throw new ProviderException("UNEXPECTED_FORMAT", "NSE closing-price file for " + date + " has an unknown layout");
        Map<String, BigDecimal> byIsin = new HashMap<>();
        Map<String, BigDecimal> bySymbol = new HashMap<>();
        Map<String, Integer> rank = new HashMap<>();
        for (List<String> r : g.rows().subList(1, g.rows().size())) {
            if (r.size() <= Math.max(isin, Math.max(sym, close))) continue;
            BigDecimal c = PriceSanity.parse(r.get(close));
            if (c == null || c.signum() <= 0) continue;
            String s = series < 0 || series >= r.size() ? "" : r.get(series).strip().toUpperCase(Locale.ROOT);
            int pref = SERIES_PREFERENCE.indexOf(s);
            pref = pref < 0 ? 99 : pref;
            String i = r.get(isin).strip().toUpperCase(Locale.ROOT);
            if (i.isEmpty() || pref < rank.getOrDefault(i, 100)) {
                if (!i.isEmpty()) {
                    byIsin.put(i, c);
                    rank.put(i, pref);
                }
                bySymbol.put(r.get(sym).strip().toUpperCase(Locale.ROOT), c);
            }
        }
        return new Day(date, byIsin, bySymbol);
    }

    private static String unzip(byte[] zip) {
        try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(zip))) {
            if (z.getNextEntry() == null) throw new ProviderException("UNEXPECTED_FORMAT", "NSE file was an empty archive");
            byte[] data = z.readNBytes(50 * 1024 * 1024);
            return new String(data, java.nio.charset.StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new ProviderException("UNEXPECTED_FORMAT", "NSE file could not be unzipped");
        }
    }

    private static int first(List<String> h, String... names) {
        for (String n : names) if (h.contains(n)) return h.indexOf(n);
        return -1;
    }

    private static boolean weekend(LocalDate d) {
        return d.getDayOfWeek() == DayOfWeek.SATURDAY || d.getDayOfWeek() == DayOfWeek.SUNDAY;
    }

    private void pause() {
        if (pauseMillis <= 0) return;
        try {
            Thread.sleep(pauseMillis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ProviderException("INTERRUPTED", "Interrupted while loading NSE history");
        }
    }
}
