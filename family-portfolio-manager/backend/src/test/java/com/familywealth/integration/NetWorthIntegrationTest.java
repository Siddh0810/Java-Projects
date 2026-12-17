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
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Net worth against PostgreSQL: investments + recorded assets − liabilities, valuation rules and history. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class NetWorthIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    static String token;
    static long member, fd, house, gold, loan;
    static final LocalDate TODAY = LocalDate.now();

    @Test @Order(1)
    void setUp() throws Exception {
        call(post("/api/v1/auth/register"), Map.of("email", "admin@example.test", "password", "Admin-Pass-123", "fullName", "Admin", "acceptTerms", true), 201);
        token = call(post("/api/v1/auth/login"), Map.of("email", "admin@example.test", "password", "Admin-Pass-123"), 200).get("accessToken").asText();
        member = call(post("/api/v1/family-members"), Map.of("fullName", "Self", "relationship", "SELF"), 201).get("id").asLong();
        long account = call(post("/api/v1/accounts"), Map.of("name", "Broker", "accountType", "DEMAT",
                "owners", new Object[]{Map.of("familyMemberId", member, "role", "PRIMARY")}), 201).get("id").asLong();
        long stock = call(post("/api/v1/instruments"), Map.of("assetType", "STOCK", "name", "Alpha", "symbol", "ALPHA", "exchange", "NSE"), 201).get("id").asLong();
        call(post("/api/v1/transactions"), Map.of("familyMemberId", member, "accountId", account, "instrumentId", stock, "type", "BUY",
                "tradeDate", TODAY.minusDays(30).toString(), "quantity", "10", "grossAmount", "10000"), 201);
        call(post("/api/v1/market-data/manual-prices"), Map.of("instrumentId", stock, "priceDate", TODAY.toString(), "price", "1200"), 201);
    }

    @Test @Order(2)
    void rejectsInconsistentItems() throws Exception {
        Map<String, Object> house = item("REAL_ESTATE", "House");
        house.put("principal", "100");
        house.put("interestRatePct", "7");
        house.put("compounding", "YEARLY");
        house.put("startDate", TODAY.minusYears(1).toString());
        assertThat(call(post("/api/v1/net-worth/items"), house, 422).toString()).contains("NW_TERMS");
        Map<String, Object> goldWithEmi = item("PHYSICAL_GOLD", "Gold");
        goldWithEmi.put("emi", "100");
        call(post("/api/v1/net-worth/items"), goldWithEmi, 422);
    }

    @Test @Order(3)
    void netWorthAddsAssetsAndSubtractsLiabilities() throws Exception {
        Map<String, Object> f = item("FIXED_DEPOSIT", "Bank FD");
        f.putAll(Map.of("principal", "100000", "interestRatePct", "7", "compounding", "QUARTERLY", "startDate", TODAY.minusYears(1).toString(),
                "maturityDate", TODAY.plusYears(2).toString()));
        fd = call(post("/api/v1/net-worth/items"), f, 201).get("id").asLong();
        Map<String, Object> h = item("REAL_ESTATE", "Flat");
        h.putAll(Map.of("ownershipPct", "50", "currentValue", "8000000", "valueAsOf", TODAY.minusDays(10).toString()));
        house = call(post("/api/v1/net-worth/items"), h, 201).get("id").asLong();
        gold = call(post("/api/v1/net-worth/items"), item("PHYSICAL_GOLD", "Gold coins"), 201).get("id").asLong();
        Map<String, Object> l = item("HOME_LOAN", "Home loan");
        l.putAll(Map.of("emi", "25000", "currentValue", "2500000"));
        loan = call(post("/api/v1/net-worth/items"), l, 201).get("id").asLong();

        JsonNode o = call(get("/api/v1/net-worth"), null, 200);
        assertThat(o.get("investments").decimalValue()).isEqualByComparingTo("12000");
        assertThat(o.get("otherAssets").decimalValue()).isEqualByComparingTo("4107185.90");     // FD 107,185.90 + half of 80 lakh
        assertThat(o.get("liabilities").decimalValue()).isEqualByComparingTo("2500000");
        assertThat(o.get("netWorth").decimalValue()).isEqualByComparingTo("1619185.90");
        assertThat(o.get("notValued").asInt()).isEqualTo(1);                                     // gold: listed, not counted as zero
        for (JsonNode line : o.get("assets")) {
            if (line.get("key").asText().equals("PHYSICAL_GOLD")) assertThat(line.hasNonNull("amount")).isFalse();   // no value, not ₹0
        }
        assertThat(o.get("history").size()).isGreaterThanOrEqualTo(12);
        JsonNode last = o.get("history").get(o.get("history").size() - 1);
        assertThat(last.get("netWorth").decimalValue()).isEqualByComparingTo("1619185.90");
    }

    @Test @Order(4)
    void valuesAreHistoryNotOverwrites() throws Exception {
        Map<String, Object> v = Map.of("asOf", TODAY.minusDays(10).toString(), "amount", "9000000");
        assertThat(call(post("/api/v1/net-worth/items/" + house + "/values"), v, 409).toString()).contains("NW_VALUE_EXISTS");
        call(post("/api/v1/net-worth/items/" + house + "/values"), Map.of("asOf", TODAY.toString(), "amount", "9000000", "source", "STATEMENT"), 201);
        call(post("/api/v1/net-worth/items/" + fd + "/values"), Map.of("asOf", TODAY.toString(), "amount", "1"), 422);   // calculated
        JsonNode values = call(get("/api/v1/net-worth/items/" + house + "/values"), null, 200);
        assertThat(values.size()).isEqualTo(2);
        assertThat(values.get(0).get("amount").decimalValue()).isEqualByComparingTo("9000000");
        assertThat(call(get("/api/v1/net-worth"), null, 200).get("otherAssets").decimalValue()).isEqualByComparingTo("4607185.90");
        call(delete("/api/v1/net-worth/items/" + house + "/values/" + values.get(0).get("id").asLong()), null, 204);
        assertThat(call(get("/api/v1/net-worth"), null, 200).get("otherAssets").decimalValue()).isEqualByComparingTo("4107185.90");
    }

    @Test @Order(5)
    void closingAndRemoving() throws Exception {
        JsonNode closed = call(post("/api/v1/net-worth/items/" + loan + "/close"), Map.of("closedOn", TODAY.toString()), 200);
        assertThat(closed.get("state").asText()).isEqualTo("CLOSED");
        JsonNode o = call(get("/api/v1/net-worth"), null, 200);
        assertThat(o.get("liabilities").decimalValue()).isEqualByComparingTo("0");
        call(delete("/api/v1/net-worth/items/" + gold), null, 204);
        call(get("/api/v1/net-worth/items/" + gold + "/values"), null, 404);
        assertThat(call(get("/api/v1/net-worth"), null, 200).get("notValued").asInt()).isZero();
    }

    private Map<String, Object> item(String category, String name) {
        return new HashMap<>(Map.of("familyMemberId", member, "category", category, "name", name));
    }

    private JsonNode call(MockHttpServletRequestBuilder b, Object body, int expected) throws Exception {
        if (token != null) b = b.header("Authorization", "Bearer " + token);
        if (body != null) b = b.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        var res = mvc.perform(b).andReturn().getResponse();
        assertThat(res.getStatus()).as(res.getContentAsString()).isEqualTo(expected);
        String content = res.getContentAsString();
        return content.isBlank() ? json.nullNode() : json.readTree(content);
    }
}
