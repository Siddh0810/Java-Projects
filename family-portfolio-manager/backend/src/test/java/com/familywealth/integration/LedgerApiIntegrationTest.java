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

import java.math.BigDecimal;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end ledger tests against a real PostgreSQL (Testcontainers). Skipped automatically when
 * Docker is not available.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class LedgerApiIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    static String adminToken;
    static String viewerToken;
    static long self, spouse, dematSelf, dematSpouse, infy;

    @Test @Order(1)
    void bootstrapAdminAndFamily() throws Exception {
        call(post("/api/v1/auth/register"), null, Map.of("email", "admin@example.test", "password", "Admin-Pass-123", "fullName", "Admin", "acceptTerms", true), 201);
        adminToken = login("admin@example.test", "Admin-Pass-123");
        self = id(call(post("/api/v1/family-members"), adminToken, Map.of("fullName", "Self", "relationship", "SELF"), 201));
        spouse = id(call(post("/api/v1/family-members"), adminToken, Map.of("fullName", "Spouse", "relationship", "SPOUSE"), 201));
        dematSelf = id(call(post("/api/v1/accounts"), adminToken, Map.of("name", "Self Demat", "accountType", "DEMAT",
                "owners", new Object[]{Map.of("familyMemberId", self, "role", "PRIMARY")}), 201));
        dematSpouse = id(call(post("/api/v1/accounts"), adminToken, Map.of("name", "Spouse Demat", "accountType", "DEMAT",
                "owners", new Object[]{Map.of("familyMemberId", spouse, "role", "PRIMARY")}), 201));
        infy = id(call(post("/api/v1/instruments"), adminToken, Map.of("assetType", "STOCK", "name", "Infosys Ltd",
                "symbol", "INFY", "exchange", "NSE"), 201));
    }

    @Test @Order(2)
    void buysSellAndIdempotency() throws Exception {
        buy(self, dematSelf, "2024-01-10", "10", "1000", "20", "k1");
        buy(self, dematSelf, "2024-02-10", "5", "600", "10", "k2");
        // Same idempotency key again -> 200 with the original, no duplicate
        var replay = mvc.perform(auth(post("/api/v1/transactions"), adminToken).header("Idempotency-Key", "k2")
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(buyBody(self, dematSelf, "2024-02-10", "5", "600", "10"))))
                .andReturn().getResponse();
        assertThat(replay.getStatus()).isEqualTo(200);

        call(post("/api/v1/transactions"), adminToken, Map.of("familyMemberId", self, "accountId", dematSelf, "instrumentId", infy,
                "type", "SELL", "tradeDate", "2024-06-01", "quantity", "12", "grossAmount", "1800", "charges", "18"), 201);
        JsonNode h = holding(self);
        assertThat(h.get("quantity").decimalValue()).isEqualByComparingTo("3");
        assertThat(h.get("realizedPnlBase").decimalValue()).isEqualByComparingTo("518");
        assertThat(!h.has("marketValueBase") || h.get("marketValueBase").isNull()).isTrue(); // no price -> null, never zero
        assertThat(h.get("valuationStatus").asText()).isEqualTo("NO_PRICE");
    }

    @Test @Order(3)
    void overSellingIsRejectedAndNothingChanges() throws Exception {
        call(post("/api/v1/transactions"), adminToken, Map.of("familyMemberId", self, "accountId", dematSelf, "instrumentId", infy,
                "type", "SELL", "tradeDate", "2024-07-01", "quantity", "100", "grossAmount", "100", "charges", "0"), 422);
        assertThat(holding(self).get("quantity").decimalValue()).isEqualByComparingTo("3");
    }

    @Test @Order(4)
    void transferConservesFamilyTotals() throws Exception {
        BigDecimal familyCostBefore = summary(null).get("investedCostBase").decimalValue();
        call(post("/api/v1/transactions/transfers"), adminToken, Map.of("fromMemberId", self, "fromAccountId", dematSelf,
                "toMemberId", spouse, "toAccountId", dematSpouse, "instrumentId", infy, "tradeDate", "2024-08-01", "quantity", "2"), 201);
        JsonNode family = summary(null);
        BigDecimal selfCost = summary(self).get("investedCostBase").decimalValue();
        BigDecimal spouseCost = summary(spouse).get("investedCostBase").decimalValue();
        // TEST 10: consolidated equals the sum of members, and a transfer creates no P&L or double count
        assertThat(family.get("investedCostBase").decimalValue()).isEqualByComparingTo(familyCostBefore);
        assertThat(selfCost.add(spouseCost)).isEqualByComparingTo(family.get("investedCostBase").decimalValue());
        assertThat(family.get("realizedPnlBase").decimalValue()).isEqualByComparingTo("518");
    }

    @Test @Order(5)
    void correctingAnOldTransactionRecalculates() throws Exception {
        // TEST 9: change the first buy's charges from 20 to 0 -> realized P&L rises by 20
        JsonNode page = call(get("/api/v1/transactions?types=BUY&memberIds=" + self), adminToken, null, 200);
        long firstBuy = page.get("content").get(1).get("id").asLong();
        call(put("/api/v1/transactions/" + firstBuy), adminToken, Map.of("reason", "Contract note shows zero brokerage",
                "transaction", buyBody(self, dematSelf, "2024-01-10", "10", "1000", "0")), 200);
        assertThat(summary(null).get("realizedPnlBase").decimalValue()).isEqualByComparingTo("538");
        JsonNode history = call(get("/api/v1/transactions/" + (firstBuy) + "/history"), adminToken, null, 200);
        assertThat(history.size()).isEqualTo(1); // the original row is preserved as SUPERSEDED
        assertThat(history.get(0).get("status").asText()).isEqualTo("SUPERSEDED");
    }

    @Test @Order(6)
    void unauthorizedMemberAccessIsBlocked() throws Exception {
        // TEST 13: a self-registered user gets their own, empty family space and cannot reach this family's records
        call(post("/api/v1/auth/register"), null, Map.of("email", "viewer@example.test", "password", "Viewer-Pass-123", "fullName", "Viewer", "acceptTerms", true), 201);
        viewerToken = login("viewer@example.test", "Viewer-Pass-123");
        assertThat(call(get("/api/v1/family-members"), viewerToken, null, 200).size()).isZero();
        call(get("/api/v1/portfolio/summary?memberIds=" + self), viewerToken, null, 403);
        call(get("/api/v1/family-members/" + self), viewerToken, null, 404);
        // A member they add lands in their own space; this family's administrator never sees it.
        long theirs = call(post("/api/v1/family-members"), viewerToken, Map.of("fullName", "X", "relationship", "OTHER"), 201).get("id").asLong();
        call(get("/api/v1/family-members/" + theirs), adminToken, null, 404);
        call(get("/api/v1/portfolio/summary"), null, null, 401);
    }

    @Test @Order(7)
    void reconciliationFindsNoMismatches() throws Exception {
        assertThat(call(get("/api/v1/admin/holdings/reconciliation"), adminToken, null, 200).size()).isZero();
    }

    // ---- helpers ----

    private void buy(long member, long account, String date, String qty, String gross, String charges, String key) throws Exception {
        mvc.perform(auth(post("/api/v1/transactions"), adminToken).header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(buyBody(member, account, date, qty, gross, charges)))).andExpect(status().isCreated());
    }

    private Map<String, Object> buyBody(long member, long account, String date, String qty, String gross, String charges) {
        return Map.of("familyMemberId", member, "accountId", account, "instrumentId", infy, "type", "BUY",
                "tradeDate", date, "quantity", qty, "grossAmount", gross, "charges", charges);
    }

    private JsonNode holding(long member) throws Exception {
        return call(get("/api/v1/portfolio/holdings?includeClosed=true&memberIds=" + member), adminToken, null, 200).get(0);
    }

    private JsonNode summary(Long member) throws Exception {
        return call(get("/api/v1/portfolio/summary" + (member == null ? "" : "?memberIds=" + member)), adminToken, null, 200);
    }

    private String login(String email, String password) throws Exception {
        return call(post("/api/v1/auth/login"), null, Map.of("email", email, "password", password), 200).get("accessToken").asText();
    }

    private static long id(JsonNode n) { return n.get("id").asLong(); }

    private MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder b, String token) {
        return token == null ? b : b.header("Authorization", "Bearer " + token);
    }

    private JsonNode call(MockHttpServletRequestBuilder b, String token, Object body, int expected) throws Exception {
        b = auth(b, token);
        if (body != null) b = b.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        var res = mvc.perform(b).andReturn().getResponse();
        assertThat(res.getStatus()).as(res.getContentAsString()).isEqualTo(expected);
        String content = res.getContentAsString();
        return content.isBlank() ? json.nullNode() : json.readTree(content);
    }
}
