package com.familywealth.integration;

import com.familywealth.snapshot.SnapshotCalculator;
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

/**
 * Daily values against PostgreSQL: rebuild from the ledger and stored prices, history, invalidation
 * by a back-dated trade, account-level fees in totals, and day change.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class SnapshotIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    static String token;
    static long member, account, stock;
    // Two consecutive weekdays a couple of weeks back, and the weekday before them.
    static final LocalDate D0 = SnapshotCalculator.weekdayOnOrBefore(LocalDate.now().minusDays(14));
    static final LocalDate D1 = SnapshotCalculator.weekdays(D0.plusDays(1), D0.plusDays(4)).getFirst();
    static final LocalDate EARLIER = SnapshotCalculator.weekdayOnOrBefore(D0.minusDays(1));

    @Test @Order(1)
    void setUp() throws Exception {
        call(post("/api/v1/auth/register"), null, Map.of("email", "admin@example.test", "password", "Admin-Pass-123", "fullName", "Admin", "acceptTerms", true), 201);
        token = call(post("/api/v1/auth/login"), null, Map.of("email", "admin@example.test", "password", "Admin-Pass-123"), 200).get("accessToken").asText();
        member = call(post("/api/v1/family-members"), token, Map.of("fullName", "Self", "relationship", "SELF"), 201).get("id").asLong();
        account = call(post("/api/v1/accounts"), token, Map.of("name", "Main", "accountType", "DEMAT",
                "owners", new Object[]{Map.of("familyMemberId", member, "role", "PRIMARY")}), 201).get("id").asLong();
        stock = call(post("/api/v1/instruments"), token, Map.of("assetType", "STOCK", "name", "Infosys", "symbol", "INFY", "exchange", "NSE"), 201).get("id").asLong();
        trade("BUY", D0, "10", "1000");
        call(post("/api/v1/market-data/manual-prices"), token, Map.of("instrumentId", stock, "priceDate", D0.toString(), "price", "100"), 201);
        call(post("/api/v1/market-data/manual-prices"), token, Map.of("instrumentId", stock, "priceDate", D1.toString(), "price", "110"), 201);
    }

    @Test @Order(2)
    void rebuildStoresDailyValues() throws Exception {
        assertThat(history().get("updating").asBoolean()).isTrue();             // the trade marked the member dirty
        JsonNode r = call(post("/api/v1/admin/snapshots/rebuild"), token, Map.of(), 200);
        assertThat(r.get("members").asInt()).isEqualTo(1);
        JsonNode h = history();
        assertThat(h.get("updating").asBoolean()).isFalse();
        JsonNode points = h.get("points");
        assertThat(points.get(0).get("date").asText()).isEqualTo(D0.toString());
        assertThat(points.get(0).get("marketValueBase").decimalValue()).isEqualByComparingTo("1000");
        assertThat(points.get(1).get("marketValueBase").decimalValue()).isEqualByComparingTo("1100");
        assertThat(points.get(1).get("totalPnlBase").decimalValue()).isEqualByComparingTo("100");
        assertThat(points.get(points.size() - 1).get("date").asText()).isEqualTo(SnapshotCalculator.weekdayOnOrBefore(LocalDate.now()).toString());
    }

    @Test @Order(3)
    void backDatedTradeInvalidatesAndRebuildMovesHistoryEarlier() throws Exception {
        trade("BUY", EARLIER, "5", "450");
        assertThat(history().get("updating").asBoolean()).isTrue();
        call(post("/api/v1/admin/snapshots/rebuild"), token, null, 200);
        JsonNode points = history().get("points");
        assertThat(points.get(0).get("date").asText()).isEqualTo(EARLIER.toString());
        assertThat(points.get(0).get("unpricedPositions").asInt()).isEqualTo(1);  // no price yet that day: counted, not zero
        assertThat(points.get(0).get("complete").asBoolean()).isFalse();
        assertThat(points.get(1).get("marketValueBase").decimalValue()).isEqualByComparingTo("1500");
    }

    @Test @Order(4)
    void accountLevelFeesCountInTotals() throws Exception {
        BigDecimalHolder before = new BigDecimalHolder(call(get("/api/v1/portfolio/summary"), token, null, 200));
        call(post("/api/v1/transactions"), token, Map.of("familyMemberId", member, "accountId", account, "type", "FEES",
                "tradeDate", D1.toString(), "grossAmount", "25"), 201);
        JsonNode after = call(get("/api/v1/portfolio/summary"), token, null, 200);
        assertThat(after.get("expensedChargesBase").decimalValue()).isEqualByComparingTo(before.charges.add(new java.math.BigDecimal("25")));
        assertThat(after.get("totalPnlBase").decimalValue()).isEqualByComparingTo(before.total.subtract(new java.math.BigDecimal("25")));
        call(post("/api/v1/admin/snapshots/rebuild"), token, null, 200);
        JsonNode points = history().get("points");
        assertThat(points.get(2).get("totalPnlBase").decimalValue()).isEqualByComparingTo("175");   // 15 × 110 − 1450 cost − 25 fee
    }

    @Test @Order(5)
    void dayChangeIsAvailable() throws Exception {
        JsonNode d = call(get("/api/v1/portfolio/day-change"), token, null, 200);
        assertThat(d.get("date").asText()).isEqualTo(SnapshotCalculator.weekdayOnOrBefore(LocalDate.now()).toString());
        assertThat(d.get("complete").asBoolean()).isTrue();
        assertThat(d.get("changeBase").decimalValue()).isEqualByComparingTo("0");   // no new prices since D1
    }

    record BigDecimalHolder(java.math.BigDecimal charges, java.math.BigDecimal total) {
        BigDecimalHolder(JsonNode s) { this(s.get("expensedChargesBase").decimalValue(), s.get("totalPnlBase").decimalValue()); }
    }

    private JsonNode history() throws Exception {
        return call(get("/api/v1/portfolio/history"), token, null, 200);
    }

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
