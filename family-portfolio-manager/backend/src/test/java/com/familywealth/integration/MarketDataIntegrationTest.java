package com.familywealth.integration;

import com.familywealth.config.AppProperties;
import com.familywealth.marketdata.provider.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/**
 * Refresh runs against PostgreSQL with providers answering from canned responses: prices stored
 * and used for valuation, idempotent re-runs, provider failures keep the last known price, and a
 * stock without a configured provider is reported (with the missing setting) rather than valued at zero.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class MarketDataIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    static final String TODAY = LocalDate.now().minusDays(1).format(DateTimeFormatter.ofPattern("dd-MMM-yyyy", Locale.ENGLISH));
    static final AtomicReference<String> AMFI_BODY = new AtomicReference<>();

    @TestConfiguration
    static class FakeProviders {
        @Bean
        @Primary
        ProviderRegistry fakeRegistry() {
            HttpFetcher amfiHttp = url -> {
                String body = AMFI_BODY.get();
                if (body == null) throw new ProviderException("PROVIDER_UNREACHABLE", "AMFI could not be reached: ConnectException");
                return body;
            };
            return new ProviderRegistry(List.of(
                    new AmfiNavProvider(new AppProperties.Amfi(true, "https://fake/NAVAll.txt", null), amfiHttp),
                    new EodhdProvider(new AppProperties.Eodhd(null, null), url -> "[]", Clock.systemUTC())));
        }
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
    static String token;
    static long member, account, fund, stock;

    @Test @Order(1)
    void setUpHoldings() throws Exception {
        call(post("/api/v1/auth/register"), null, Map.of("email", "admin@example.test", "password", "Admin-Pass-123", "fullName", "Admin", "acceptTerms", true), 201);
        token = call(post("/api/v1/auth/login"), null, Map.of("email", "admin@example.test", "password", "Admin-Pass-123"), 200).get("accessToken").asText();
        member = call(post("/api/v1/family-members"), token, Map.of("fullName", "Self", "relationship", "SELF"), 201).get("id").asLong();
        account = call(post("/api/v1/accounts"), token, Map.of("name", "Main", "accountType", "DEMAT",
                "owners", new Object[]{Map.of("familyMemberId", member, "role", "PRIMARY")}), 201).get("id").asLong();
        fund = call(post("/api/v1/instruments"), token, Map.of("assetType", "MUTUAL_FUND", "name", "Axis Bluechip Direct Growth",
                "schemeCode", "120465"), 201).get("id").asLong();
        stock = call(post("/api/v1/instruments"), token, Map.of("assetType", "STOCK", "name", "Infosys", "symbol", "INFY", "exchange", "NSE"), 201).get("id").asLong();
        call(post("/api/v1/transactions"), token, Map.of("familyMemberId", member, "accountId", account, "instrumentId", fund,
                "type", "SIP_PURCHASE", "tradeDate", "2024-01-05", "quantity", "100", "grossAmount", "5000"), 201);
        call(post("/api/v1/transactions"), token, Map.of("familyMemberId", member, "accountId", account, "instrumentId", stock,
                "type", "BUY", "tradeDate", "2024-01-05", "quantity", "2", "grossAmount", "3000"), 201);
    }

    @Test @Order(2)
    void refreshStoresNavAndExplainsUnpricedStock() throws Exception {
        AMFI_BODY.set("Scheme Code;ISIN Div Payout/ ISIN Growth;ISIN Div Reinvestment;Scheme Name;Net Asset Value;Date\n"
                + "120465;INF846K01DP8;-;Axis Bluechip Fund - Direct Plan - Growth;58.1200;" + TODAY + "\n");
        JsonNode runs = call(post("/api/v1/market-data/refresh"), token, Map.of(), 200);
        JsonNode prices = runs.get(0);
        assertThat(prices.get("status").asText()).isEqualTo("SUCCEEDED");
        assertThat(prices.get("updated").asInt()).isEqualTo(1);
        assertThat(prices.get("unsupported").asInt()).isGreaterThanOrEqualTo(1);    // the stock, plus benchmark ETFs (no NSE source in this test)
        assertThat(prices.get("messages").toString()).contains("EODHD_API_KEY");

        JsonNode coverage = call(get("/api/v1/market-data/coverage"), token, null, 200);
        assertThat(coverage.toString()).contains("\"provider\":\"AMFI\"").contains("EODHD_API_KEY");

        JsonNode summary = call(get("/api/v1/portfolio/summary"), token, null, 200);
        assertThat(summary.get("marketValueBase").decimalValue()).isEqualByComparingTo("5812");   // fund only; stock is unpriced, not zero
        assertThat(summary.get("valuationComplete").asBoolean()).isFalse();
    }

    @Test @Order(3)
    void rerunIsIdempotent() throws Exception {
        JsonNode prices = call(post("/api/v1/market-data/refresh"), token, Map.of("includeFx", false), 200).get(0);
        assertThat(prices.get("updated").asInt()).isZero();
        assertThat(prices.get("unchanged").asInt()).isEqualTo(1);
    }

    @Test @Order(4)
    void providerOutageKeepsLastKnownPrice() throws Exception {
        AMFI_BODY.set(null);
        JsonNode prices = call(post("/api/v1/market-data/refresh"), token, Map.of("includeFx", false), 200).get(0);
        assertThat(prices.get("status").asText()).isEqualTo("FAILED");
        assertThat(prices.get("messages").toString()).contains("could not be reached");
        assertThat(call(get("/api/v1/portfolio/summary"), token, null, 200).get("marketValueBase").decimalValue()).isEqualByComparingTo("5812");
        assertThat(call(get("/api/v1/market-data/runs"), token, null, 200).size()).isGreaterThanOrEqualTo(3);
    }

    @Test @Order(5)
    void aSecondRefreshWhileOneIsRunningIsRefusedPolitely() throws Exception {
        jdbc.update("insert into market_data_runs (run_type, trigger_type, status, heartbeat_at) values ('PRICES', 'SCHEDULED', 'RUNNING', now())");
        try {
            assertThat(call(post("/api/v1/market-data/refresh"), token, null, 409).get("code").asText()).isEqualTo("REFRESH_IN_PROGRESS");
        } finally {
            jdbc.update("update market_data_runs set status = 'ABANDONED' where status = 'RUNNING'");
        }
    }

    private JsonNode call(MockHttpServletRequestBuilder b, String tok, Object body, int expected) throws Exception {
        if (tok != null) b = b.header("Authorization", "Bearer " + tok);
        if (body != null) b = b.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        var res = mvc.perform(b).andReturn().getResponse();
        assertThat(res.getStatus()).as(res.getContentAsString()).isEqualTo(expected);
        String content = res.getContentAsString();
        return content.isBlank() ? json.nullNode() : json.readTree(content);
    }
}
