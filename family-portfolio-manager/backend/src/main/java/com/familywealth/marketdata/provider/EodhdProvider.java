package com.familywealth.marketdata.provider;

import com.familywealth.config.AppProperties;
import com.familywealth.instrument.Instrument;
import com.familywealth.marketdata.DataQuality;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;

/**
 * Stocks, ETFs and exchange rates from EOD Historical Data (eodhd.com). Requires EODHD_API_KEY;
 * without it the provider reports itself as not configured and nothing is fetched.
 * <p>
 * Latest quotes come from the real-time endpoint (delayed by the exchange/plan, so stored as
 * DELAYED, never LIVE). History uses the end-of-day endpoint's unadjusted close, because the
 * ledger itself applies splits and bonuses.
 */
public class EodhdProvider implements MarketDataProvider {
    public static final String CODE = "EODHD";
    private static final int BATCH = 15;
    private static final Map<String, String> SUFFIX = Map.of("NSE", "NSE", "BSE", "BSE", "NASDAQ", "US", "NYSE", "US", "LSE", "LSE");
    private static final Map<String, ZoneId> ZONES = Map.of(
            "NSE", ZoneId.of("Asia/Kolkata"), "BSE", ZoneId.of("Asia/Kolkata"), "US", ZoneId.of("America/New_York"),
            "LSE", ZoneId.of("Europe/London"), "FOREX", ZoneId.of("UTC"));

    private final AppProperties.Eodhd config;
    private final HttpFetcher http;
    private final Clock clock;
    private final ObjectMapper json = new ObjectMapper();

    public EodhdProvider(AppProperties.Eodhd config, HttpFetcher http, Clock clock) {
        this.config = config;
        this.http = http;
        this.clock = clock;
    }

    @Override public String code() { return CODE; }

    @Override
    public ProviderStatus status() {
        boolean ok = config.configured();
        return new ProviderStatus(CODE, "EOD Historical Data", "Stocks & ETFs (NSE, BSE, US, LSE), exchange rates", true, ok,
                ok ? List.of() : List.of("EODHD_API_KEY"),
                ok ? "Quotes are delayed by the exchange/plan and are labelled DELAYED, never LIVE."
                        : "Not configured (EODHD_API_KEY from eodhd.com). Without it, NSE-listed stocks and ETFs still get NSE's daily closing prices, "
                        + "but BSE-only shares, US/LSE stocks and exchange rates have no automatic price, and there are no intraday quotes.");
    }

    @Override
    public boolean supports(Instrument i) {
        return !i.getAssetType().isMutualFund() && ticker(i) != null;
    }

    /** Provider ticker: explicit override, else SYMBOL.EXCHANGE (e.g. INFY.NSE, AAPL.US). */
    public static String ticker(Instrument i) {
        String override = i.getProviderSymbol();
        if (override != null && !override.isBlank()) {
            if (override.contains(".")) return override.toUpperCase(Locale.ROOT);
            String sfx = i.getExchange() == null ? null : SUFFIX.get(i.getExchange());
            return sfx == null ? null : override.toUpperCase(Locale.ROOT) + "." + sfx;
        }
        if (i.getSymbol() == null || i.getExchange() == null) return null;
        String sfx = SUFFIX.get(i.getExchange());
        return sfx == null ? null : i.getSymbol().toUpperCase(Locale.ROOT) + "." + sfx;
    }

    @Override
    public List<ProviderPrice> latest(Collection<Instrument> instruments) {
        requireKey();
        Map<String, List<Instrument>> byTicker = new LinkedHashMap<>();
        for (Instrument i : instruments) {
            String t = ticker(i);
            if (t != null) byTicker.computeIfAbsent(t, k -> new ArrayList<>()).add(i);
        }
        List<String> tickers = new ArrayList<>(byTicker.keySet());
        List<ProviderPrice> out = new ArrayList<>();
        for (int from = 0; from < tickers.size(); from += BATCH) {
            List<String> batch = tickers.subList(from, Math.min(tickers.size(), from + BATCH));
            String url = config.baseUrl() + "/real-time/" + enc(batch.getFirst()) + "?fmt=json&api_token=" + enc(config.apiKey())
                    + (batch.size() > 1 ? "&s=" + String.join(",", batch.subList(1, batch.size()).stream().map(EodhdProvider::enc).toList()) : "");
            JsonNode root = read(http.get(url));
            List<JsonNode> quotes = new ArrayList<>();
            if (root.isArray()) root.forEach(quotes::add); else quotes.add(root);
            for (JsonNode q : quotes) {
                String code = q.path("code").asText("").toUpperCase(Locale.ROOT);
                List<Instrument> targets = byTicker.get(code);
                if (targets == null && batch.size() == 1) targets = byTicker.get(batch.getFirst());
                if (targets == null) continue;
                BigDecimal price = PriceSanity.parse(q.path("close").asText(null));
                long ts = q.path("timestamp").asLong(0);
                if (price == null || price.signum() <= 0 || ts <= 0) continue;
                Instant at = Instant.ofEpochSecond(ts);
                LocalDate date = at.atZone(zoneOf(code)).toLocalDate();
                for (Instrument i : targets) {
                    out.add(new ProviderPrice(i.getId(), date, price, i.getCurrency(), "LAST", DataQuality.DELAYED, at));
                }
            }
        }
        return out;
    }

    @Override
    public List<ProviderPrice> history(Instrument instrument, LocalDate from, LocalDate to) {
        requireKey();
        String t = ticker(instrument);
        if (t == null) throw new ProviderException("UNSUPPORTED", "No EODHD ticker for this instrument");
        JsonNode root = read(http.get(config.baseUrl() + "/eod/" + enc(t) + "?fmt=json&period=d&from=" + from + "&to=" + to
                + "&api_token=" + enc(config.apiKey())));
        if (!root.isArray()) throw new ProviderException("UNEXPECTED_FORMAT", "EODHD history response was not a list");
        List<ProviderPrice> out = new ArrayList<>();
        for (JsonNode n : root) {
            LocalDate d;
            try {
                d = LocalDate.parse(n.path("date").asText());
            } catch (DateTimeException e) {
                continue;
            }
            BigDecimal close = PriceSanity.parse(n.path("close").asText(null));
            if (close == null || close.signum() <= 0) continue;
            out.add(new ProviderPrice(instrument.getId(), d, close, instrument.getCurrency(), "CLOSE", DataQuality.END_OF_DAY, null));
        }
        return out;
    }

    @Override public boolean supportsFx() { return true; }

    @Override
    public Optional<ProviderFxRate> fx(String from, String to) {
        requireKey();
        LocalDate today = LocalDate.now(clock);
        String pair = from + to + ".FOREX";
        JsonNode root = read(http.get(config.baseUrl() + "/eod/" + enc(pair) + "?fmt=json&period=d&from=" + today.minusDays(10)
                + "&to=" + today + "&api_token=" + enc(config.apiKey())));
        if (!root.isArray() || root.isEmpty()) return Optional.empty();
        for (int k = root.size() - 1; k >= 0; k--) {
            JsonNode n = root.get(k);
            BigDecimal close = PriceSanity.parse(n.path("close").asText(null));
            if (close == null || close.signum() <= 0) continue;
            try {
                return Optional.of(new ProviderFxRate(from, to, LocalDate.parse(n.path("date").asText()), close));
            } catch (DateTimeException e) {
                // try the previous row
            }
        }
        return Optional.empty();
    }

    private void requireKey() {
        if (!config.configured()) throw new ProviderException("NOT_CONFIGURED", "EODHD_API_KEY is not set");
    }

    private JsonNode read(String body) {
        try {
            return json.readTree(body);
        } catch (Exception e) {
            throw new ProviderException("UNEXPECTED_FORMAT", "EODHD returned something that is not JSON");
        }
    }

    private static ZoneId zoneOf(String code) {
        int dot = code.lastIndexOf('.');
        return dot < 0 ? ZoneId.of("UTC") : ZONES.getOrDefault(code.substring(dot + 1), ZoneId.of("UTC"));
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
