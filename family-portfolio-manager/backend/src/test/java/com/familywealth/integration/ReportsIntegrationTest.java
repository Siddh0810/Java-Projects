package com.familywealth.integration;

import com.familywealth.reports.CapitalGainsRules;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Capital gains and dividend reports against PostgreSQL. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ReportsIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    static String token;
    static long member, account, stock;
    static final LocalDate SOLD = LocalDate.now().minusDays(20);
    static final LocalDate BOUGHT_LONG_AGO = SOLD.minusDays(500), BOUGHT_RECENTLY = SOLD.minusDays(100);
    static final String FY = CapitalGainsRules.financialYear(SOLD);

    @Test @Order(1)
    void setUp() throws Exception {
        call(post("/api/v1/auth/register"), null, Map.of("email", "admin@example.test", "password", "Admin-Pass-123", "fullName", "Admin", "acceptTerms", true), 201);
        token = call(post("/api/v1/auth/login"), null, Map.of("email", "admin@example.test", "password", "Admin-Pass-123"), 200).get("accessToken").asText();
        member = call(post("/api/v1/family-members"), token, Map.of("fullName", "Self", "relationship", "SELF"), 201).get("id").asLong();
        account = call(post("/api/v1/accounts"), token, Map.of("name", "Broker", "accountType", "DEMAT",
                "owners", new Object[]{Map.of("familyMemberId", member, "role", "PRIMARY")}), 201).get("id").asLong();
        stock = call(post("/api/v1/instruments"), token, Map.of("assetType", "STOCK", "name", "Alpha", "symbol", "ALPHA", "exchange", "NSE"), 201).get("id").asLong();
        trade("BUY", BOUGHT_LONG_AGO, "10", "1000");
        trade("BUY", BOUGHT_RECENTLY, "10", "1500");
        trade("SELL", SOLD, "15", "2400");                 // FIFO: 10 long-term lots + 5 short-term
        trade("BUY", SOLD, "2", "300");
        trade("SELL", SOLD, "2", "310");                   // same day: FIFO still sells the older lot first
        Map<String, Object> div = new HashMap<>(Map.of("familyMemberId", member, "accountId", account, "instrumentId", stock, "type", "DIVIDEND",
                "tradeDate", SOLD.toString(), "grossAmount", "100", "taxes", "10"));
        call(post("/api/v1/transactions"), token, div, 201);
    }

    @Test @Order(2)
    void capitalGainsSplitByHoldingPeriod() throws Exception {
        JsonNode g = call(get("/api/v1/reports/capital-gains?fy=" + enc(FY)), token, null, 200);
        assertThat(g.get("financialYear").asText()).isEqualTo(FY);
        Map<String, JsonNode> byTerm = new HashMap<>();
        for (JsonNode t : g.get("totals")) byTerm.put(t.get("term").asText(), t);
        assertThat(byTerm.get("LONG_TERM").get("cost").decimalValue()).isEqualByComparingTo("1000");     // the 10 lots bought 500 days earlier
        assertThat(byTerm.get("SHORT_TERM").get("sales").asInt()).isGreaterThanOrEqualTo(1);
        assertThat(g.get("notes").toString()).contains("STT");
    }

    @Test @Order(3)
    void dividendRegisterAndCsv() throws Exception {
        JsonNode d = call(get("/api/v1/reports/dividends?fy=" + enc(FY)), token, null, 200);
        assertThat(d.get("gross").decimalValue()).isEqualByComparingTo("100");
        assertThat(d.get("tds").decimalValue()).isEqualByComparingTo("10");
        assertThat(d.get("net").decimalValue()).isEqualByComparingTo("90");
        assertThat(d.get("byMonth").size()).isEqualTo(12);
        var res = mvc.perform(get("/api/v1/reports/capital-gains.csv?fy=" + enc(FY)).header("Authorization", "Bearer " + token)).andReturn().getResponse();
        assertThat(res.getStatus()).isEqualTo(200);
        String csv = res.getContentAsString(StandardCharsets.UTF_8);
        assertThat(csv).contains("Financial year,Member,Investment").contains("LONG_TERM").contains("Alpha");
    }

    private static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }

    private void trade(String type, LocalDate date, String qty, String gross) throws Exception {
        call(post("/api/v1/transactions"), token, Map.of("familyMemberId", member, "accountId", account, "instrumentId", stock,
                "type", type, "tradeDate", date.toString(), "quantity", qty, "grossAmount", gross), 201);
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
