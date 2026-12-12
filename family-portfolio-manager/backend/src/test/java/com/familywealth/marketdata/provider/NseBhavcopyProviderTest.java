package com.familywealth.marketdata.provider;

import com.familywealth.instrument.Instrument;
import com.familywealth.marketdata.DataQuality;
import com.familywealth.transaction.domain.AssetType;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static com.familywealth.marketdata.provider.ProvidersTest.instrument;
import static org.assertj.core.api.Assertions.*;

class NseBhavcopyProviderTest {

    static byte[] zip(String name, String csv) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream(); ZipOutputStream z = new ZipOutputStream(out)) {
            z.putNextEntry(new ZipEntry(name));
            z.write(csv.getBytes(StandardCharsets.UTF_8));
            z.closeEntry();
            z.finish();
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    static final String UDIFF = """
            TradDt,BizDt,Sgmt,Src,FinInstrmTp,FinInstrmId,ISIN,TckrSymb,SctySrs,XpryDt,FininstrmActlXpryDt,StrkPric,OptnTp,FinInstrmNm,OpnPric,HghPric,LwPric,ClsPric,LastPric
            2026-03-06,2026-03-06,CM,NSE,STK,1,INE000A01011,ALPHA,EQ,,,,,ALPHA LTD,100,105,99,104.5,104.6
            2026-03-06,2026-03-06,CM,NSE,STK,2,INE000A01011,ALPHA,BL,,,,,ALPHA LTD,90,90,90,90,90
            2026-03-06,2026-03-06,CM,NSE,STK,3,INF000X01011,GOLDX,EQ,,,,,GOLD ETF,60,61,59,60.25,60.3
            """;
    static final String LEGACY = """
            SYMBOL,SERIES,OPEN,HIGH,LOW,CLOSE,LAST,PREVCLOSE,TOTTRDQTY,TOTTRDVAL,TIMESTAMP,TOTALTRADES,ISIN,
            ALPHA,EQ,50,51,49,50.5,50.4,49,100,5000,02-JAN-2023,10,INE000A01011,
            """;

    /** Answers only the URLs given; everything else is a 404 (holiday / not published). */
    static final class Files implements HttpFetcher {
        final Map<String, byte[]> files = new HashMap<>();
        final List<String> asked = new ArrayList<>();

        @Override public String get(String url) { return new String(getBytes(url), StandardCharsets.UTF_8); }

        @Override public byte[] getBytes(String url) {
            asked.add(url);
            return files.entrySet().stream().filter(e -> url.endsWith(e.getKey())).map(Map.Entry::getValue).findFirst()
                    .orElseThrow(() -> new ProviderException("NOT_FOUND", "404"));
        }
    }

    final Instrument alpha = instrument(1, AssetType.STOCK, "ALPHA", "NSE", "INE000A01011", null, "INR");
    final Instrument gold = instrument(2, AssetType.ETF, "GOLDX", "NSE", "INF000X01011", null, "INR");
    final Instrument bseOnly = instrument(3, AssetType.STOCK, "543210", "BSE", "INE999Z01011", null, "INR");

    @Test
    void latestFallsBackToTheMostRecentFileAndPrefersTheEqSeries() {
        Files http = new Files();
        http.files.put("BhavCopy_NSE_CM_0_0_0_20260306_F_0000.csv.zip", zip("x.csv", UDIFF));
        // Sunday 8 March: Sat/Sun skipped, Friday 6 March found
        NseBhavcopyProvider p = new NseBhavcopyProvider(true, http, Clock.fixed(Instant.parse("2026-03-08T12:00:00Z"), ZoneOffset.UTC), 0);
        List<ProviderPrice> got = p.latest(List.of(alpha, gold));
        assertThat(got).extracting(ProviderPrice::price).containsExactly(new java.math.BigDecimal("104.5"), new java.math.BigDecimal("60.25"));
        assertThat(got.getFirst().priceDate()).isEqualTo(LocalDate.of(2026, 3, 6));
        assertThat(got.getFirst().quality()).isEqualTo(DataQuality.END_OF_DAY);
        assertThat(http.asked).noneMatch(u -> u.contains("20260307") || u.contains("20260308"));
    }

    @Test
    void historyReadsBothFormatsAndSkipsHolidays() {
        Files http = new Files();
        http.files.put("BhavCopy_NSE_CM_0_0_0_20260306_F_0000.csv.zip", zip("x.csv", UDIFF));
        http.files.put("historical/EQUITIES/2023/JAN/cm02JAN2023bhav.csv.zip", zip("cm02JAN2023bhav.csv", LEGACY));
        NseBhavcopyProvider p = new NseBhavcopyProvider(true, http, Clock.systemUTC(), 0);
        List<ProviderPrice> old = p.historyBatch(List.of(alpha), LocalDate.of(2023, 1, 2), LocalDate.of(2023, 1, 3));
        assertThat(old).singleElement().extracting(ProviderPrice::price).isEqualTo(new java.math.BigDecimal("50.5"));
        List<ProviderPrice> recent = p.historyBatch(List.of(alpha, gold), LocalDate.of(2026, 3, 5), LocalDate.of(2026, 3, 6));
        assertThat(recent).hasSize(2);                                            // 5 March: no file (holiday) → no price, not zero
    }

    @Test
    void onlyNseListedNonFundInstrumentsAreSupported() {
        NseBhavcopyProvider p = new NseBhavcopyProvider(true, new Files(), Clock.systemUTC(), 0);
        assertThat(p.supports(alpha)).isTrue();
        assertThat(p.supports(bseOnly)).isFalse();
        assertThat(p.supports(instrument(4, AssetType.MUTUAL_FUND, null, null, null, "120465", "INR"))).isFalse();
    }

    @Test
    void unknownLayoutIsAnError() {
        assertThatThrownBy(() -> NseBhavcopyProvider.parse(LocalDate.now(), "A,B\n1,2\n"))
                .isInstanceOf(ProviderException.class).hasMessageContaining("unknown layout");
    }
}
