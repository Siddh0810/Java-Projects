package com.familywealth.marketdata.provider;

import com.familywealth.config.AppProperties;
import com.familywealth.marketdata.IntradayQuotes;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Intraday quotes from EODHD's real-time endpoint (delayed about 15 minutes, depending on the plan). Each symbol is
 * cached for a minute so a page refresh or the midday check does not call the provider again and again.
 */
@Component
public class EodhdIntradayQuotes implements IntradayQuotes {
    private static final Logger log = LoggerFactory.getLogger(EodhdIntradayQuotes.class);
    private static final int BATCH = 15;
    private static final Duration CACHE = Duration.ofMinutes(1);

    private final AppProperties.Eodhd config;
    private final HttpFetcher http;
    private final ObjectMapper json = new ObjectMapper();
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    private record Cached(Quote quote, Instant fetched) {}

    @org.springframework.beans.factory.annotation.Autowired
    public EodhdIntradayQuotes(AppProperties props) {
        this(props.marketData().eodhd(), new JdkHttpFetcher("EODHD", props.marketData().httpTimeout()));
    }

    EodhdIntradayQuotes(AppProperties.Eodhd config, HttpFetcher http) {
        this.config = config;
        this.http = http;
    }

    @Override public boolean configured() { return config.configured(); }

    @Override
    public String problem() {
        return configured() ? null : "Live prices need EODHD_API_KEY from eodhd.com on a plan that includes real-time (delayed) quotes.";
    }

    @Override
    public Optional<String> symbolOf(com.familywealth.instrument.Instrument instrument) {
        return Optional.ofNullable(EodhdProvider.ticker(instrument));
    }

    @Override
    public Map<String, Quote> quotes(Collection<String> symbols) {
        Map<String, Quote> out = new LinkedHashMap<>();
        if (!configured() || symbols.isEmpty()) return out;
        Instant now = Instant.now();
        List<String> wanted = new ArrayList<>();
        for (String s : new LinkedHashSet<>(symbols)) {
            Cached c = cache.get(s);
            if (c != null && c.fetched().plus(CACHE).isAfter(now)) { if (c.quote() != null) out.put(s, c.quote()); }
            else wanted.add(s);
        }
        for (int from = 0; from < wanted.size(); from += BATCH) {
            List<String> batch = wanted.subList(from, Math.min(wanted.size(), from + BATCH));
            try {
                String url = config.baseUrl() + "/real-time/" + enc(batch.getFirst()) + "?fmt=json&api_token=" + enc(config.apiKey())
                        + (batch.size() > 1 ? "&s=" + String.join(",", batch.subList(1, batch.size()).stream().map(EodhdIntradayQuotes::enc).toList()) : "");
                JsonNode root = json.readTree(http.get(url));
                List<JsonNode> rows = new ArrayList<>();
                if (root.isArray()) root.forEach(rows::add); else rows.add(root);
                Set<String> answered = new HashSet<>();
                for (JsonNode q : rows) {
                    String code = q.path("code").asText("").toUpperCase(Locale.ROOT);
                    if (code.isEmpty() && batch.size() == 1) code = batch.getFirst();
                    Quote quote = parse(code, q);
                    if (quote != null && batch.contains(code)) { out.put(code, quote); cache.put(code, new Cached(quote, now)); answered.add(code); }
                }
                for (String s : batch) if (!answered.contains(s)) cache.put(s, new Cached(null, now));
            } catch (Exception e) {
                // A provider failure means "no quote", never a made-up one; the screen says the price is missing.
                log.warn("Intraday quotes failed for {}: {}", batch, e.getMessage());
            }
        }
        return out;
    }

    static Quote parse(String code, JsonNode q) {
        BigDecimal last = PriceSanity.parse(q.path("close").asText(null));
        BigDecimal prev = PriceSanity.parse(q.path("previousClose").asText(null));
        long ts = q.path("timestamp").asLong(0);
        if (last == null || last.signum() <= 0 || prev == null || prev.signum() <= 0 || ts <= 0) return null;
        BigDecimal change = last.subtract(prev).multiply(BigDecimal.valueOf(100)).divide(prev, 4, RoundingMode.HALF_EVEN);
        return new Quote(code, last, prev, change, Instant.ofEpochSecond(ts));
    }

    private static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }
}
