package com.familywealth.integration;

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

import java.time.LocalDate;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Returns from the ledger against PostgreSQL: XIRR, unavailability when unpriced, transfers, benchmark. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class AnalyticsIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    static String token;
    static long self, spouse, acctSelf, acctSpouse, stock;
    static final LocalDate BOUGHT = LocalDate.now().minusDays(400), SOLD = LocalDate.now().minusDays(200), TODAY = LocalDate.now();

    @Test @Order(1)
    void setUp() throws Exception {
        call(post("/api/v1/auth/register"), null, Map.of("email", "admin@example.test", "password", "Admin-Pass-123", "fullName", "Admin", "acceptTerms", true), 201);
        token = call(post("/api/v1/auth/login"), null, Map.of("email", "admin@example.test", "password", "Admin-Pass-123"), 200).get("accessToken").asText();
        self = call(post("/api/v1/family-members"), token, Map.of("fullName", "Self", "relationship", "SELF"), 201).get("id").asLong();
        spouse = call(post("/api/v1/family-members"), token, Map.of("fullName", "Spouse", "relationship", "SPOUSE"), 201).get("id").asLong();
        acctSelf = account("Self demat", self);
        acctSpouse = account("Spouse demat", spouse);
        stock = call(post("/api/v1/instruments"), token, Map.of("assetType", "STOCK", "name", "Alpha", "symbol", "ALPHA", "exchange", "NSE"), 201).get("id").asLong();
        txn(Map.of("familyMemberId", self, "accountId", acctSelf, "instrumentId", stock, "type", "BUY", "tradeDate", BOUGHT.toString(), "quantity", "10", "grossAmount", "1000"));
        txn(Map.of("familyMemberId", self, "accountId", acctSelf, "instrumentId", stock, "type", "SELL", "tradeDate", SOLD.toString(), "quantity", "4", "grossAmount", "480"));
        txn(Map.of("familyMemberId", self, "accountId", acctSelf, "instrumentId", stock, "type", "DIVIDEND", "tradeDate", SOLD.toString(), "grossAmount", "30"));
    }

    @Test @Order(2)
    void unpricedHoldingMakesXirrUnavailableNotZero() throws Exception {
        JsonNode r = returns(null);
        assertThat(r.has("xirr")).isFalse();
        assertThat(r.get("reason").asText()).contains("no price");
        assertThat(r.get("moneyIn").decimalValue()).isEqualByComparingTo("1000");
        assertThat(r.get("moneyOut").decimalValue()).isEqualByComparingTo("510");
    }

    @Test @Order(3)
    void xirrAndPerHoldingReturns() throws Exception {
        price(stock, TODAY, "110");
        JsonNode r = returns(null);
        assertThat(r.get("currentValue").decimalValue()).isEqualByComparingTo("660");        // 6 × 110
        assertThat(r.get("gain").decimalValue()).isEqualByComparingTo("170");               // 510 + 660 − 1000
        assertThat(r.get("xirr").decimalValue()).isBetween(new java.math.BigDecimal("20.2"), new java.math.BigDecimal("20.3"));   // −1000 at day 0, +510 at day 200, +660 at day 400 → 20.24%
        JsonNode h = r.get("holdings").get(0);
        assertThat(h.get("absoluteReturnPct").decimalValue()).isEqualByComparingTo("17.00");
        assertThat(r.get("byMember").size()).isEqualTo(1);
    }

    @Test @Order(4)
    void giftToSpouseIsNotAFlowForTheFamilyButIsForEachMember() throws Exception {
        java.math.BigDecimal familyBefore = returns(null).get("xirr").decimalValue();
        call(post("/api/v1/transactions/transfers"), token, Map.of("fromMemberId", self, "fromAccountId", acctSelf, "toMemberId", spouse,
                "toAccountId", acctSpouse, "instrumentId", stock, "tradeDate", SOLD.plusDays(10).toString(), "quantity", "2"), 201);
        assertThat(returns(null).get("xirr").decimalValue()).isEqualByComparingTo(familyBefore);
        JsonNode spouseView = call(get("/api/v1/analytics/returns?memberIds=" + spouse), token, null, 200);
        assertThat(spouseView.get("moneyIn").decimalValue()).isEqualByComparingTo("200");    // 2 shares at their carried cost of 100
        assertThat(spouseView.get("currentValue").decimalValue()).isEqualByComparingTo("220");
    }

    @Test @Order(5)
    void benchmarkOnTheSameCashFlows() throws Exception {
        JsonNode bench = returns(null).get("benchmarks");
        assertThat(bench.get(0).get("symbol").asText()).isEqualTo("NIFTYBEES");
        assertThat(bench.get(0).get("reason").asText()).contains("No price history");
        long nifty = call(get("/api/v1/instruments?q=NIFTYBEES"), token, null, 200).get("content").get(0).get("id").asLong();
        price(nifty, BOUGHT, "200");
        price(nifty, SOLD, "220");
        price(nifty, TODAY, "250");
        JsonNode n = returns(null).get("benchmarks").get(0);
        // 1000 buys 5 units at 200; 510 out at 220 sells 2.318…; 2.6818… × 250
        assertThat(n.get("valueToday").decimalValue()).isEqualByComparingTo("670.45");
        assertThat(n.has("xirr")).isTrue();
    }

    private JsonNode returns(Long member) throws Exception {
        return call(get("/api/v1/analytics/returns?detail=true" + (member == null ? "" : "&memberIds=" + member)), token, null, 200);
    }

    private long account(String name, long member) throws Exception {
        return call(post("/api/v1/accounts"), token, Map.of("name", name, "accountType", "DEMAT",
                "owners", new Object[]{Map.of("familyMemberId", member, "role", "PRIMARY")}), 201).get("id").asLong();
    }

    private void txn(Map<String, Object> body) throws Exception {
        call(post("/api/v1/transactions"), token, body, 201);
    }

    private void price(long instrument, LocalDate date, String price) throws Exception {
        call(post("/api/v1/market-data/manual-prices"), token, Map.of("instrumentId", instrument, "priceDate", date.toString(), "price", price), 201);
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
