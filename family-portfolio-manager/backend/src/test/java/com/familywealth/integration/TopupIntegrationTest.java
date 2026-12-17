package com.familywealth.integration;

import com.familywealth.instrument.Instrument;
import com.familywealth.marketdata.IntradayQuotes;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Lumpsum Check end to end, with a fake quote feed whose prices the test sets. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {"app.topup.scheduler-enabled=false", "app.security.registration-mode=OPEN"})
@Testcontainers(disabledWithoutDocker = true)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class TopupIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    /** Quotes the test controls; "configured" can be switched off to see the no-feed message. */
    static final Map<String, IntradayQuotes.Quote> FEED = new ConcurrentHashMap<>();
    static volatile boolean feedOn = true;

    @TestConfiguration
    static class FakeFeed {
        @Bean @Primary
        IntradayQuotes fakeQuotes() {
            return new IntradayQuotes() {
                public boolean configured() { return feedOn; }
                public String problem() { return feedOn ? null : "Live prices need EODHD_API_KEY"; }
                public Optional<String> symbolOf(Instrument i) { return i.getSymbol() == null ? Optional.empty() : Optional.of(i.getSymbol() + ".NSE"); }
                public Map<String, Quote> quotes(Collection<String> symbols) {
                    Map<String, Quote> out = new HashMap<>();
                    if (feedOn) symbols.forEach(s -> { if (FEED.containsKey(s)) out.put(s, FEED.get(s)); });
                    return out;
                }
            };
        }
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired com.familywealth.topup.TopupService service;
    static String owner, other;
    static long nifty50Fund, nextFund, juniorBees, stock, ruleA;

    static void quote(String symbol, String changePct, Instant at) {
        FEED.put(symbol, new IntradayQuotes.Quote(symbol, new BigDecimal("100"), new BigDecimal("101"), new BigDecimal(changePct), at));
    }

    @Test @Order(1)
    void setUp() throws Exception {
        owner = signUp("owner@example.test");
        other = signUp("other@example.test");   // a second family (open sign-up in this test)
        nifty50Fund = call(post("/api/v1/instruments"), owner, Map.of("assetType", "MUTUAL_FUND", "name", "Nifty 50 Index Fund", "schemeCode", "900001"), 201).get("id").asLong();
        nextFund = call(post("/api/v1/instruments"), owner, Map.of("assetType", "MUTUAL_FUND", "name", "Nifty Next 50 Index Fund", "schemeCode", "900002"), 201).get("id").asLong();
        juniorBees = call(post("/api/v1/instruments"), owner, Map.of("assetType", "ETF", "name", "Nifty Next 50 ETF", "symbol", "JUNIORBEES", "exchange", "NSE"), 201).get("id").asLong();
        stock = call(post("/api/v1/instruments"), owner, Map.of("assetType", "STOCK", "name", "Some Stock", "symbol", "SOMESTK", "exchange", "NSE"), 201).get("id").asLong();
    }

    @Test @Order(2)
    void rulesAreValidatedAndOnlyOnePerFund() throws Exception {
        ruleA = call(post("/api/v1/topup/rules"), owner, rule(nifty50Fund, "INDEX", "NIFTY_50", null, "1.5"), 201).get("ruleId").asLong();
        call(post("/api/v1/topup/rules"), owner, rule(nextFund, "ETF", null, juniorBees, "1.0"), 201);
        assertThat(call(post("/api/v1/topup/rules"), owner, rule(nifty50Fund, "INDEX", "SENSEX", null, "2"), 409).get("code").asText()).isEqualTo("TOPUP_RULE_EXISTS");
        assertThat(call(post("/api/v1/topup/rules"), owner, rule(stock, "INDEX", "NIFTY_50", null, "2"), 422).get("code").asText()).isEqualTo("TOPUP_NOT_A_FUND");
        assertThat(call(post("/api/v1/topup/rules"), owner, rule(nextFund, "ETF", null, stock, "2"), 409).get("code").asText()).isEqualTo("TOPUP_RULE_EXISTS");
        call(post("/api/v1/topup/rules"), owner, rule(nifty50Fund, "INDEX", null, null, "2"), 409);
        call(post("/api/v1/topup/rules"), owner, rule(nifty50Fund, "INDEX", "NIFTY_50", null, "0"), 400);
        call(post("/api/v1/topup/rules"), owner, rule(nifty50Fund, "INDEX", "NIFTY_50", null, "25"), 400);
    }

    @Test @Order(3)
    void todaysFiguresAreShownMostNegativeFirstAndCompareWithTheRule() throws Exception {
        quote("NSEI.INDX", "-1.80", Instant.now().minus(Duration.ofMinutes(15)));
        quote("JUNIORBEES.NSE", "-0.60", Instant.now().minus(Duration.ofMinutes(15)));
        JsonNode o = call(get("/api/v1/topup"), owner, null, 200);
        JsonNode s = o.get("signals");
        assertThat(s.size()).isEqualTo(2);
        assertThat(s.get(0).get("fundName").asText()).isEqualTo("Nifty 50 Index Fund");           // -1.80 before -0.60
        assertThat(s.get(0).get("changePct").decimalValue()).isEqualByComparingTo("-1.80");
        assertThat(s.get(0).get("meetsRule").asBoolean()).isTrue();
        assertThat(s.get(1).get("meetsRule").asBoolean()).isFalse();                                // -0.60 is not beyond 1.0
        assertThat(s.get(1).get("referenceLabel").asText()).contains("JUNIORBEES");
    }

    @Test @Order(4)
    void theMiddayCheckAlertsOncePerDay() throws Exception {
        assertThat(service.checkAll().alerts()).isEqualTo(1);
        assertThat(service.checkAll().alerts()).isZero();                                           // not again today
        JsonNode n = call(get("/api/v1/notifications?limit=20"), owner, null, 200);
        assertThat(n.toString()).contains("Nifty 50 Index Fund").contains("down 1.8% today");
        assertThat(jdbc.queryForObject("select count(*) from notifications where type = 'TOPUP_SIGNAL'", Integer.class)).isEqualTo(1);
    }

    @Test @Order(5)
    void yesterdaysPricesAndAMissingFeedNeverLookLikeAFall() throws Exception {
        jdbc.update("update topup_rules set last_alerted_on = null");
        quote("NSEI.INDX", "-4.00", Instant.now().minus(Duration.ofDays(1)));
        JsonNode s = call(get("/api/v1/topup"), owner, null, 200).get("signals");
        JsonNode nifty = s.get(0).get("fundName").asText().startsWith("Nifty 50") ? s.get(0) : s.get(1);
        assertThat(nifty.get("status").asText()).isEqualTo("NOT_TODAY");
        assertThat(nifty.path("changePct").isMissingNode() || nifty.path("changePct").isNull()).isTrue();
        assertThat(service.checkAll().alerts()).isZero();

        feedOn = false;
        try {
            JsonNode o = call(get("/api/v1/topup"), owner, null, 200);
            assertThat(o.get("pricesConfigured").asBoolean()).isFalse();
            assertThat(o.get("signals").get(0).get("status").asText()).isEqualTo("NOT_CONFIGURED");
            assertThat(o.get("signals").get(0).path("changePct").isMissingNode() || o.get("signals").get(0).path("changePct").isNull()).isTrue();
        } finally {
            feedOn = true;
        }
    }

    @Test @Order(6)
    void rulesArePrivateToTheirUser() throws Exception {
        assertThat(call(get("/api/v1/topup"), other, null, 200).get("signals").size()).isZero();
        call(put("/api/v1/topup/rules/" + ruleA), other, rule(nifty50Fund, "INDEX", "NIFTY_50", null, "1"), 404);
        call(delete("/api/v1/topup/rules/" + ruleA), other, null, 404);
        call(post("/api/v1/topup/check"), other, null, 403);
        call(delete("/api/v1/topup/rules/" + ruleA), owner, null, 204);
    }

    private Map<String, Object> rule(long fund, String kind, String index, Long etf, String drop) {
        Map<String, Object> m = new HashMap<>(Map.of("instrumentId", fund, "referenceKind", kind, "dropPct", drop));
        if (index != null) m.put("indexCode", index);
        if (etf != null) m.put("etfId", etf);
        return m;
    }

    private String signUp(String email) throws Exception {
        call(post("/api/v1/auth/register"), null, Map.of("email", email, "password", "Topup-Pass-123", "fullName", "T", "acceptTerms", true), 201);
        return call(post("/api/v1/auth/login"), null, Map.of("email", email, "password", "Topup-Pass-123"), 200).get("accessToken").asText();
    }

    private JsonNode call(MockHttpServletRequestBuilder b, String tok, Object body, int expected) throws Exception {
        if (tok != null) b = b.header("Authorization", "Bearer " + tok);
        if (body != null) b = b.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        var res = mvc.perform(b).andReturn().getResponse();
        assertThat(res.getStatus()).as(res.getContentAsString()).isEqualTo(expected);
        String content = res.getContentAsString(StandardCharsets.UTF_8);
        return content.isBlank() ? json.nullNode() : json.readTree(content);
    }
}
