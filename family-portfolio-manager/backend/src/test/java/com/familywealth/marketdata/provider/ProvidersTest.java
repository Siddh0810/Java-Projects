package com.familywealth.marketdata.provider;

import com.familywealth.config.AppProperties;
import com.familywealth.instrument.Instrument;
import com.familywealth.marketdata.DataQuality;
import com.familywealth.transaction.domain.AssetType;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.*;

/** Providers parse recorded responses; no network access. */
class ProvidersTest {

    static Instrument instrument(long id, AssetType type, String symbol, String exchange, String isin, String scheme, String currency) {
        Instrument i = new Instrument();
        ReflectionTestUtils.setField(i, "id", id);
        i.setAssetType(type);
        i.setName(symbol != null ? symbol + " Ltd" : "Scheme " + scheme);
        i.setSymbol(symbol);
        i.setExchange(exchange);
        i.setIsin(isin);
        i.setSchemeCode(scheme);
        i.setCurrency(currency);
        return i;
    }

    /** Records requested URLs and answers from a map keyed by URL substring. */
    static final class FakeHttp implements HttpFetcher {
        final Map<String, String> responses;
        final List<String> urls = new ArrayList<>();

        FakeHttp(Map<String, String> responses) { this.responses = responses; }

        @Override public String get(String url) {
            urls.add(url);
            return responses.entrySet().stream().filter(e -> url.contains(e.getKey())).map(Map.Entry::getValue).findFirst()
                    .orElseThrow(() -> new ProviderException("NOT_FOUND", "no fake response"));
        }
    }

    static final String AMFI_FILE = """
            Scheme Code;ISIN Div Payout/ ISIN Growth;ISIN Div Reinvestment;Scheme Name;Net Asset Value;Date

            Open Ended Schemes(Equity Scheme - Large Cap Fund)

            Axis Mutual Fund

            120465;INF846K01DP8;-;Axis Bluechip Fund - Direct Plan - Growth;58.1200;05-Mar-2024
            120466;INF846K01DQ6;INF846K01DR4;Axis Bluechip Fund - Direct Plan - IDCW;20.5000;05-Mar-2024
            999999;-;-;Wound up scheme;N.A.;05-Mar-2024
            """;

    @Nested
    class Amfi {
        @Test
        void parsesAndSkipsHeadingsAndMissingNavs() {
            AmfiNavParser.Result r = AmfiNavParser.parse(AMFI_FILE);
            assertThat(r.navs()).hasSize(2);
            assertThat(r.skippedRows()).isEqualTo(1);
            AmfiNavParser.Nav n = r.navs().get(1);
            assertThat(n.schemeCode()).isEqualTo("120466");
            assertThat(n.isins()).containsExactly("INF846K01DQ6", "INF846K01DR4");
            assertThat(n.nav()).isEqualByComparingTo("20.5");
            assertThat(n.date()).isEqualTo(LocalDate.of(2024, 3, 5));
        }

        @Test
        void matchesBySchemeCodeThenIsinAndNeverInventsPrices() {
            FakeHttp http = new FakeHttp(Map.of("NAVAll", AMFI_FILE));
            AmfiNavProvider p = new AmfiNavProvider(new AppProperties.Amfi(true, "https://x/NAVAll.txt", null), http);
            Instrument byCode = instrument(1, AssetType.MUTUAL_FUND, null, null, null, "120465", "INR");
            Instrument byIsin = instrument(2, AssetType.MUTUAL_FUND, null, null, "INF846K01DR4", null, "INR");
            Instrument woundUp = instrument(3, AssetType.MUTUAL_FUND, null, null, null, "999999", "INR");
            List<ProviderPrice> got = p.latest(List.of(byCode, byIsin, woundUp));
            assertThat(got).extracting(ProviderPrice::instrumentId).containsExactly(1L, 2L);
            assertThat(got.getFirst().quality()).isEqualTo(DataQuality.END_OF_DAY);
            assertThat(got.getFirst().priceType()).isEqualTo("NAV");
            assertThat(http.urls).hasSize(1);
        }

        @Test
        void rejectsUnexpectedFormat() {
            assertThatThrownBy(() -> AmfiNavParser.parse("<html>maintenance</html>"))
                    .isInstanceOf(ProviderException.class).hasMessageContaining("NAV table");
        }
    }

    @Nested
    class MfApi {
        @Test
        void historyWithinRangeSortedAndClean() {
            String body = """
                    {"meta":{"scheme_code":120465},"data":[
                      {"date":"06-03-2024","nav":"58.30000"},
                      {"date":"05-03-2024","nav":"58.12000"},
                      {"date":"04-03-2024","nav":"0.00000"},
                      {"date":"01-01-2023","nav":"40.00000"}],"status":"SUCCESS"}""";
            MfApiProvider p = new MfApiProvider(true, "https://api.example/mf", new FakeHttp(Map.of("/mf/120465", body)));
            List<ProviderPrice> got = p.history(instrument(1, AssetType.MUTUAL_FUND, null, null, null, "120465", "INR"),
                    LocalDate.of(2024, 3, 1), LocalDate.of(2024, 3, 31));
            assertThat(got).extracting(ProviderPrice::priceDate).containsExactly(LocalDate.of(2024, 3, 5), LocalDate.of(2024, 3, 6));
        }
    }

    @Nested
    class Eodhd {
        final Clock clock = Clock.fixed(Instant.parse("2024-03-06T12:00:00Z"), ZoneId.of("Asia/Kolkata"));
        final Instrument infy = instrument(1, AssetType.STOCK, "INFY", "NSE", null, null, "INR");
        final Instrument mm = instrument(2, AssetType.STOCK, "M&M", "NSE", null, null, "INR");
        final Instrument aapl = instrument(3, AssetType.STOCK, "AAPL", "NASDAQ", null, null, "USD");

        @Test
        void tickersFromSymbolExchangeOrOverride() {
            assertThat(EodhdProvider.ticker(infy)).isEqualTo("INFY.NSE");
            assertThat(EodhdProvider.ticker(aapl)).isEqualTo("AAPL.US");
            Instrument bse = instrument(4, AssetType.STOCK, "RELIANCE", "BSE", null, null, "INR");
            bse.setProviderSymbol("500325");
            assertThat(EodhdProvider.ticker(bse)).isEqualTo("500325.BSE");
            bse.setProviderSymbol("reliance.bse");
            assertThat(EodhdProvider.ticker(bse)).isEqualTo("RELIANCE.BSE");
            assertThat(EodhdProvider.ticker(instrument(5, AssetType.STOCK, "X", "OTHER", null, null, "INR"))).isNull();
        }

        @Test
        void notConfiguredNamesTheMissingKeyAndFetchesNothing() {
            FakeHttp http = new FakeHttp(Map.of());
            EodhdProvider p = new EodhdProvider(new AppProperties.Eodhd("", null), http, clock);
            assertThat(p.status().configured()).isFalse();
            assertThat(p.status().missingSettings()).containsExactly("EODHD_API_KEY");
            assertThatThrownBy(() -> p.latest(List.of(infy))).isInstanceOf(ProviderException.class);
            assertThat(http.urls).isEmpty();
        }

        @Test
        void batchQuotesAreDelayedAndDatedInExchangeTime() {
            // 2024-03-05 10:00 UTC = 15:30 IST; 2024-03-05 21:00 UTC = 16:00 New York
            String body = """
                    [{"code":"INFY.NSE","timestamp":1709632800,"close":1612.35},
                     {"code":"M&M.NSE","timestamp":1709632800,"close":"NA"},
                     {"code":"AAPL.US","timestamp":1709672400,"close":170.12}]""";
            FakeHttp http = new FakeHttp(Map.of("/real-time/", body));
            EodhdProvider p = new EodhdProvider(new AppProperties.Eodhd("secret-key", "https://e.example/api"), http, clock);
            List<ProviderPrice> got = p.latest(List.of(infy, mm, aapl));
            assertThat(got).extracting(ProviderPrice::instrumentId).containsExactly(1L, 3L);   // "NA" is not a price
            assertThat(got.getFirst().quality()).isEqualTo(DataQuality.DELAYED);
            assertThat(got.getFirst().priceDate()).isEqualTo(LocalDate.of(2024, 3, 5));
            assertThat(got.get(1).priceDate()).isEqualTo(LocalDate.of(2024, 3, 5));
            assertThat(got.get(1).currency()).isEqualTo("USD");
            assertThat(http.urls.getFirst()).contains("/real-time/INFY.NSE").contains("s=M%26M.NSE,AAPL.US");
        }

        @Test
        void singleQuoteObjectAndHistoryUsesUnadjustedClose() {
            FakeHttp http = new FakeHttp(Map.of(
                    "/real-time/", "{\"code\":\"INFY\",\"timestamp\":1709632800,\"close\":1612.35}",
                    "/eod/INFY.NSE", """
                            [{"date":"2024-03-04","close":1600.0,"adjusted_close":800.0},
                             {"date":"2024-03-05","close":1612.35,"adjusted_close":806.17}]"""));
            EodhdProvider p = new EodhdProvider(new AppProperties.Eodhd("k", "https://e.example/api"), http, clock);
            assertThat(p.latest(List.of(infy))).singleElement().extracting(ProviderPrice::price).isEqualTo(new BigDecimal("1612.35"));
            List<ProviderPrice> h = p.history(infy, LocalDate.of(2024, 3, 1), LocalDate.of(2024, 3, 5));
            assertThat(h).extracting(ProviderPrice::price).containsExactly(new BigDecimal("1600.0"), new BigDecimal("1612.35"));
            assertThat(h.getFirst().quality()).isEqualTo(DataQuality.END_OF_DAY);
        }

        @Test
        void fxTakesLatestValidClose() {
            FakeHttp http = new FakeHttp(Map.of("/eod/USDINR.FOREX", """
                    [{"date":"2024-03-04","close":82.9},{"date":"2024-03-05","close":82.85},{"date":"2024-03-06","close":0}]"""));
            EodhdProvider p = new EodhdProvider(new AppProperties.Eodhd("k", "https://e.example/api"), http, clock);
            ProviderFxRate r = p.fx("USD", "INR").orElseThrow();
            assertThat(r.date()).isEqualTo(LocalDate.of(2024, 3, 5));
            assertThat(r.rate()).isEqualByComparingTo("82.85");
        }
    }

    @Nested
    class Registry {
        final AmfiNavProvider amfi = new AmfiNavProvider(new AppProperties.Amfi(true, null, null), url -> AMFI_FILE);
        final MfApiProvider mfapi = new MfApiProvider(true, null, url -> "{}");
        final EodhdProvider eodhdOff = new EodhdProvider(new AppProperties.Eodhd(null, null), url -> "[]", Clock.systemUTC());

        @Test
        void picksByCapabilityAndExplainsGaps() {
            ProviderRegistry r = new ProviderRegistry(List.of(amfi, mfapi, eodhdOff));
            Instrument fund = instrument(1, AssetType.MUTUAL_FUND, null, null, null, "120465", "INR");
            Instrument stock = instrument(2, AssetType.STOCK, "INFY", "NSE", null, null, "INR");
            Instrument fd = instrument(3, AssetType.FIXED_DEPOSIT, null, null, null, null, "INR");
            assertThat(r.forLatest(fund)).containsSame(amfi);
            assertThat(r.forHistory(fund)).containsSame(mfapi);
            assertThat(r.forLatest(stock)).isEmpty();
            assertThat(r.unavailableReason(stock, false)).contains("EODHD_API_KEY");
            assertThat(r.unavailableReason(fd, false)).contains("Enter prices manually");
            assertThat(r.forFx()).isEmpty();
        }
    }

    @Test
    void sanityRejectsNonPricesAndFutureDates() {
        LocalDate today = LocalDate.of(2024, 3, 6);
        assertThat(PriceSanity.problem(new BigDecimal("10"), today, today)).isNull();
        assertThat(PriceSanity.problem(BigDecimal.ZERO, today, today)).contains("not positive");
        assertThat(PriceSanity.problem(new BigDecimal("10"), today.plusDays(5), today)).contains("future");
        assertThat(PriceSanity.parse("N.A.")).isNull();
        assertThat(PriceSanity.parse("1,234.50")).isEqualByComparingTo("1234.50");
    }
}
