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

import java.nio.charset.StandardCharsets;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Regression tests for the defects found in exploratory QA (one test per defect). */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class QaRegressionIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    static String admin, member;
    static long asha, ravi, account, stock, fresh;

    @Test @Order(1)
    void setUp() throws Exception {
        call(post("/api/v1/auth/register"), null, Map.of("email", "admin@example.test", "password", "Admin-Pass-123", "fullName", "Admin", "acceptTerms", true), 201);
        admin = login("admin@example.test", "Admin-Pass-123");
        asha = call(post("/api/v1/family-members"), admin, Map.of("fullName", "Asha", "relationship", "SELF"), 201).get("id").asLong();
        ravi = call(post("/api/v1/family-members"), admin, Map.of("fullName", "Ravi", "relationship", "SPOUSE"), 201).get("id").asLong();
        account = call(post("/api/v1/accounts"), admin, Map.of("name", "Broker", "accountType", "DEMAT",
                "owners", List.of(Map.of("familyMemberId", asha, "role", "PRIMARY"))), 201).get("id").asLong();
        stock = call(post("/api/v1/instruments"), admin, Map.of("assetType", "STOCK", "name", "Alpha", "symbol", "ALPHA", "exchange", "NSE"), 201).get("id").asLong();
        fresh = call(post("/api/v1/instruments"), admin, Map.of("assetType", "STOCK", "name", "Newly Priced", "symbol", "NEWP", "exchange", "NSE"), 201).get("id").asLong();
        long u = call(post("/api/v1/admin/users"), admin, Map.of("email", "asha@example.test", "fullName", "Asha", "temporaryPassword", "Asha-Pass-1234",
                "roles", new String[]{"FAMILY_MEMBER"}, "linkedMemberId", asha), 201).get("id").asLong();
        member = login("asha@example.test", "Asha-Pass-1234");
        assertThat(u).isPositive();
    }

    @Test @Order(2)
    void badPagingIsClampedNotAServerError() throws Exception {
        assertThat(call(get("/api/v1/transactions?page=-1"), admin, null, 200).get("page").asInt()).isZero();
        assertThat(call(get("/api/v1/transactions?size=0"), admin, null, 200).get("size").asInt()).isEqualTo(1);
        assertThat(call(get("/api/v1/transactions?size=100000"), admin, null, 200).get("size").asInt()).isEqualTo(200);
        call(get("/api/v1/instruments?page=-5&size=-1"), admin, null, 200);
        call(get("/api/v1/imports?page=-1&size=0"), admin, null, 200);
        call(get("/api/v1/audit-logs?page=-1&size=0"), admin, null, 200);
    }

    @Test @Order(3)
    void clientMistakesGetTheRightStatusNot500() throws Exception {
        assertThat(call(get("/api/v1/no-such-thing"), admin, null, 404).get("code").asText()).isEqualTo("NOT_FOUND");
        assertThat(call(patch("/api/v1/family-members/" + asha), admin, Map.of(), 405).get("code").asText()).isEqualTo("METHOD_NOT_ALLOWED");
        var plain = mvc.perform(post("/api/v1/family-members").header("Authorization", "Bearer " + admin).contentType(MediaType.TEXT_PLAIN).content("hi"))
                .andReturn().getResponse();
        assertThat(plain.getStatus()).isEqualTo(415);
        var notMultipart = mvc.perform(post("/api/v1/documents").header("Authorization", "Bearer " + admin).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andReturn().getResponse();
        assertThat(notMultipart.getStatus()).isBetween(400, 415);
        call(get("/api/v1/transactions?memberIds=abc"), admin, null, 400);
    }

    @Test @Order(4)
    void aRefusedCsvDownloadSays403NotSignedOut() throws Exception {
        var r = mvc.perform(get("/api/v1/transactions/export?memberIds=" + ravi).header("Authorization", "Bearer " + member).accept("text/csv"))
                .andReturn().getResponse();
        assertThat(r.getStatus()).isEqualTo(403);
        assertThat(r.getContentAsString()).contains("FORBIDDEN");
        var json406 = mvc.perform(get("/api/v1/transactions/export").header("Authorization", "Bearer " + admin).accept(MediaType.APPLICATION_JSON))
                .andReturn().getResponse();
        assertThat(json406.getStatus()).isEqualTo(406);                                         // not "malformed request" via /transactions/{id}
    }

    @Test @Order(5)
    void typoYearsAndNoOpSplitsAreRejected() throws Exception {
        Map<String, Object> buy = new HashMap<>(Map.of("familyMemberId", asha, "accountId", account, "instrumentId", stock, "type", "BUY",
                "tradeDate", "1850-01-01", "quantity", "1", "grossAmount", "100"));
        assertThat(call(post("/api/v1/transactions"), admin, buy, 422).get("code").asText()).isEqualTo("DATE_TOO_EARLY");
        buy.put("tradeDate", "0025-03-01");
        call(post("/api/v1/transactions"), admin, buy, 422);
        buy.put("tradeDate", LocalDate.now().minusDays(40).toString());
        call(post("/api/v1/transactions"), admin, buy, 201);
        Map<String, Object> split = Map.of("familyMemberId", asha, "accountId", account, "instrumentId", stock, "type", "STOCK_SPLIT",
                "tradeDate", LocalDate.now().minusDays(30).toString(), "ratioFrom", "2", "ratioTo", "2");
        assertThat(call(post("/api/v1/transactions"), admin, split, 422).get("code").asText()).isEqualTo("RATIO_NO_CHANGE");
    }

    @Test @Order(6)
    void anOwnerCannotBeListedTwice() throws Exception {
        var r = call(post("/api/v1/accounts"), admin, Map.of("name", "X", "accountType", "DEMAT",
                "owners", List.of(Map.of("familyMemberId", asha, "role", "PRIMARY"), Map.of("familyMemberId", asha, "role", "JOINT"))), 422);
        assertThat(r.get("code").asText()).isEqualTo("DUPLICATE_OWNER");
    }

    @Test @Order(7)
    void aNewPasswordMustDiffer() throws Exception {
        assertThat(call(post("/api/v1/auth/change-password"), member, Map.of("currentPassword", "Asha-Pass-1234", "newPassword", "Asha-Pass-1234"), 422)
                .get("code").asText()).isEqualTo("SAME_PASSWORD");
    }

    @Test @Order(8)
    void dayChangeCountsOnlyHoldingsPricedOnBothDays() throws Exception {
        LocalDate day = weekdayOnOrBefore(LocalDate.now()), prev = weekdayOnOrBefore(day.minusDays(1));
        trade(stock, prev.minusDays(10), "10", "1000");     // 10 more Alpha (now 11), priced both days: 100 -> 110
        trade(fresh, prev.minusDays(10), "5", "500");       // priced only today: must not look like a one-day gain
        price(stock, prev, "100");
        price(stock, day, "110");
        price(fresh, day, "250");
        JsonNode dc = call(get("/api/v1/portfolio/day-change?memberIds=" + asha), admin, null, 200);
        assertThat(dc.get("changeBase").decimalValue()).isEqualByComparingTo("110");          // 11 shares x +10, nothing from the new price
        assertThat(dc.get("changePct").decimalValue()).isEqualByComparingTo("10.00");
        assertThat(dc.get("complete").asBoolean()).isFalse();
        assertThat(dc.get("note").asText()).contains("1 holding(s) without a price on both days");
        assertThat(dc.get("marketValueBase").decimalValue()).isEqualByComparingTo("2460");    // 11 x 110 + 5 x 250: the full value is still shown
    }

    private static LocalDate weekdayOnOrBefore(LocalDate d) {
        while (d.getDayOfWeek() == DayOfWeek.SATURDAY || d.getDayOfWeek() == DayOfWeek.SUNDAY) d = d.minusDays(1);
        return d;
    }

    private void trade(long instrument, LocalDate date, String qty, String gross) throws Exception {
        call(post("/api/v1/transactions"), admin, Map.of("familyMemberId", asha, "accountId", account, "instrumentId", instrument, "type", "BUY",
                "tradeDate", date.toString(), "quantity", qty, "grossAmount", gross), 201);
    }

    private void price(long instrument, LocalDate d, String p) throws Exception {
        call(post("/api/v1/market-data/manual-prices"), admin, Map.of("instrumentId", instrument, "priceDate", d.toString(), "price", p), 201);
    }

    private String login(String email, String password) throws Exception {
        return call(post("/api/v1/auth/login"), null, Map.of("email", email, "password", password), 200).get("accessToken").asText();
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
