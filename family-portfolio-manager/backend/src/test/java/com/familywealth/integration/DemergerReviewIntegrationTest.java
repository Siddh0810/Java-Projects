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
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/**
 * A parent bought at ₹100/share whose demerger a broker report expressed as: parent at the reduced
 * ₹60 plus placeholder purchases of two new companies at ₹25 and ₹15, all on the original date.
 * The review restates it as full-cost purchase + demerger on the real date + reversed placeholders.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class DemergerReviewIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    static String token;
    static long member, account, parent, childA, childB, childC;
    static final LocalDate BOUGHT = LocalDate.now().minusDays(90), DEMERGED = LocalDate.now().minusDays(40), SOLD = LocalDate.now().minusDays(10);
    static final String NOTE = "Shares received in a demerger; cost and date as apportioned by Groww";

    @Test @Order(1)
    void setUp() throws Exception {
        call(post("/api/v1/auth/register"), null, Map.of("email", "admin@example.test", "password", "Admin-Pass-123", "fullName", "Admin", "acceptTerms", true), 201);
        token = call(post("/api/v1/auth/login"), null, Map.of("email", "admin@example.test", "password", "Admin-Pass-123"), 200).get("accessToken").asText();
        member = call(post("/api/v1/family-members"), token, Map.of("fullName", "Self", "relationship", "SELF"), 201).get("id").asLong();
        account = call(post("/api/v1/accounts"), token, Map.of("name", "Broker", "accountType", "DEMAT",
                "owners", new Object[]{Map.of("familyMemberId", member, "role", "PRIMARY")}), 201).get("id").asLong();
        parent = instrument("PARENT");
        childA = instrument("CHILDA");
        childB = instrument("CHILDB");
        childC = instrument("CHILDC");
        buy(parent, BOUGHT, "10", "500", null);
        buy(childA, BOUGHT, "10", "250", NOTE);
        buy(childB, BOUGHT, "10", "150", NOTE);
        // not labelled by the broker: only detectable because it first traded long after its "purchase"
        buy(childC, BOUGHT, "10", "100", null);
        price(parent, BOUGHT, "100");
        price(childC, SOLD, "12");
        call(post("/api/v1/transactions"), token, Map.of("familyMemberId", member, "accountId", account, "instrumentId", childA,
                "type", "SELL", "tradeDate", SOLD.toString(), "quantity", "4", "grossAmount", "160"), 201);
    }

    @Test @Order(2)
    void detectsTheDemergerWithItsParent() throws Exception {
        JsonNode c = call(get("/api/v1/corporate-actions/demerger-review"), token, null, 200);
        assertThat(c.size()).isEqualTo(1);
        assertThat(c.get(0).get("suggestedParentId").asLong()).isEqualTo(parent);
        assertThat(c.get(0).get("children").size()).isEqualTo(3);
    }

    @Test @Order(3)
    void previewChangesNothing() throws Exception {
        JsonNode r = call(post("/api/v1/corporate-actions/demerger-review/preview"), token, request(DEMERGED), 200);
        assertThat(r.get("preview").asBoolean()).isTrue();
        assertThat(r.get("costAddedToParent").decimalValue()).isEqualByComparingTo("500");
        assertThat(r.get("parentCostOnDemergerDateBefore").decimalValue()).isEqualByComparingTo("1000");
        assertThat(r.get("parentCostAfter").decimalValue()).isEqualByComparingTo("500");
        assertThat(holding(parent).get("costBasisBase").decimalValue()).isEqualByComparingTo("500");
        assertThat(call(get("/api/v1/transactions?size=50"), token, null, 200).get("totalElements").asInt()).isEqualTo(5);
    }

    @Test @Order(4)
    void aDateBeforeThePurchaseIsRejected() throws Exception {
        call(post("/api/v1/corporate-actions/demerger-review"), token, request(BOUGHT.minusDays(1)), 422);
    }

    @Test @Order(5)
    void recordsTheDemergerProperly() throws Exception {
        BigDecimal realizedBefore = summary().get("realizedPnlBase").decimalValue();
        JsonNode r = call(post("/api/v1/corporate-actions/demerger-review"), token, request(DEMERGED), 200);
        assertThat(r.get("preview").asBoolean()).isFalse();
        assertThat(r.get("children").get(0).get("costApportionPct").decimalValue()).isEqualByComparingTo("0.25");      // 250 of 1000
        assertThat(r.get("children").get(1).get("costApportionPct").decimalValue()).isEqualByComparingTo("0.2");       // 150 of the remaining 750
        assertThat(r.get("children").get(2).get("costApportionPct").decimalValue()).isEqualByComparingTo("0.1666666667"); // 100 of 600

        assertThat(holding(parent).get("costBasisBase").decimalValue()).isEqualByComparingTo("500");
        assertThat(holding(childC).get("costBasisBase").decimalValue()).isEqualByComparingTo("100");
        assertThat(holding(childA).get("quantity").decimalValue()).isEqualByComparingTo("6");
        assertThat(holding(childA).get("costBasisBase").decimalValue()).isEqualByComparingTo("150");
        assertThat(holding(childB).get("costBasisBase").decimalValue()).isEqualByComparingTo("150");
        assertThat(summary().get("realizedPnlBase").decimalValue()).isEqualByComparingTo(realizedBefore);   // the sale's cost is unchanged

        // the parent purchase now carries the full original cost, and its imported version is kept in history
        JsonNode parentTxns = call(get("/api/v1/transactions?types=BUY&size=50"), token, null, 200).get("content");
        JsonNode parentBuy = null;
        for (JsonNode t : parentTxns) if (t.get("instrumentId").asLong() == parent) parentBuy = t;
        assertThat(parentBuy.get("grossAmount").decimalValue()).isEqualByComparingTo("1000");
        JsonNode history = call(get("/api/v1/transactions/" + parentBuy.get("id").asLong() + "/history"), token, null, 200);
        assertThat(history.size()).isEqualTo(2);                                          // current version + the imported original
        assertThat(history.get(1).get("status").asText()).isEqualTo("SUPERSEDED");
        assertThat(history.get(1).get("grossAmount").decimalValue()).isEqualByComparingTo("500");

        assertThat(call(get("/api/v1/corporate-actions/demerger-review"), token, null, 200).size()).isZero();
        assertThat(call(get("/api/v1/admin/holdings/reconciliation"), token, null, 200).size()).isZero();
    }

    private Map<String, Object> request(LocalDate date) {
        Map<String, Object> m = new HashMap<>();
        m.put("familyMemberId", member);
        m.put("accountId", account);
        m.put("parentInstrumentId", parent);
        m.put("childInstrumentIds", List.of(childA, childB, childC));
        m.put("demergerDate", date.toString());
        return m;
    }

    private void price(long instrument, LocalDate date, String price) throws Exception {
        call(post("/api/v1/market-data/manual-prices"), token, Map.of("instrumentId", instrument, "priceDate", date.toString(), "price", price), 201);
    }

    private long instrument(String symbol) throws Exception {
        return call(post("/api/v1/instruments"), token, Map.of("assetType", "STOCK", "name", symbol + " Ltd", "symbol", symbol, "exchange", "NSE"), 201).get("id").asLong();
    }

    private void buy(long instrument, LocalDate date, String qty, String gross, String notes) throws Exception {
        Map<String, Object> body = new HashMap<>(Map.of("familyMemberId", member, "accountId", account, "instrumentId", instrument,
                "type", "BUY", "tradeDate", date.toString(), "quantity", qty, "grossAmount", gross));
        if (notes != null) body.put("notes", notes);
        call(post("/api/v1/transactions"), token, body, 201);
    }

    private JsonNode holding(long instrument) throws Exception {
        for (JsonNode h : call(get("/api/v1/portfolio/holdings?includeClosed=true"), token, null, 200)) {
            if (h.get("instrumentId").asLong() == instrument) return h;
        }
        throw new AssertionError("no holding for " + instrument);
    }

    private JsonNode summary() throws Exception {
        return call(get("/api/v1/portfolio/summary"), token, null, 200);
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
