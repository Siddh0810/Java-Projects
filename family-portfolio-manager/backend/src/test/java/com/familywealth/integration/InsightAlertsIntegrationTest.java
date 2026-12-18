package com.familywealth.integration;

import com.familywealth.insights.InsightAlerts;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Alerts from Insights: asset mix drift (admins), tax-free allowance unused near 31 March, goals behind; once per period. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {"app.security.registration-mode=OPEN", "app.security.auth-rate-limit-per-minute=1000"})
@Testcontainers(disabledWithoutDocker = true)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class InsightAlertsIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired InsightAlerts alerts;
    static final String PW = "Alerts-Pass-123";
    static final LocalDate DECEMBER = LocalDate.of(2026, 12, 16), FEBRUARY = LocalDate.of(2027, 2, 15);
    static String admin, member;

    @Test @Order(1)
    void setUp() throws Exception {
        admin = signUp("admin@al.test", "Alerts family");
        long asha = call(post("/api/v1/family-members"), admin, Map.of("fullName", "Asha", "relationship", "SELF"), 201).get("id").asLong();
        long acc = call(post("/api/v1/accounts"), admin, Map.of("name", "Demat", "accountType", "DEMAT", "owners", List.of(Map.of("familyMemberId", asha, "role", "PRIMARY"))), 201).get("id").asLong();
        long infy = call(post("/api/v1/instruments"), admin, Map.of("assetType", "STOCK", "name", "Infosys Ltd", "symbol", "INFY", "exchange", "NSE", "isin", "INE009A01021"), 201).get("id").asLong();
        call(post("/api/v1/transactions"), admin, Map.of("familyMemberId", asha, "accountId", acc, "instrumentId", infy, "type", "BUY", "tradeDate", "2024-01-10",
                "quantity", "100", "grossAmount", "100000", "charges", "0"), 201);
        call(post("/api/v1/market-data/manual-prices"), admin, Map.of("instrumentId", infy, "priceDate", LocalDate.now().toString(), "price", "1500"), 201);
        call(put("/api/v1/insights/allocation/targets"), admin, Map.of("targets", List.of(Map.of("assetClass", "DEBT", "targetPct", 100))), 200);
        long goal = call(post("/api/v1/insights/goals"), admin, Map.of("name", "House", "targetAmount", "5000000", "targetDate", "2031-12-31"), 201).get("id").asLong();
        long holding = call(get("/api/v1/portfolio/holdings"), admin, null, 200).get(0).get("holdingId").asLong();
        call(put("/api/v1/insights/goals/" + goal + "/links"), admin, Map.of("links", List.of(Map.of("kind", "HOLDING", "refId", holding))), 204);
        long u = call(post("/api/v1/admin/users"), admin, Map.of("email", "m@al.test", "fullName", "Member", "temporaryPassword", PW, "roles", List.of("FAMILY_MEMBER")), 201).get("id").asLong();
        call(put("/api/v1/admin/users/" + u + "/permissions"), admin, Map.of("permissions", List.of(Map.of("familyMemberId", asha, "canView", true, "canEdit", true))), 200);
        member = login("m@al.test");
    }

    @Test @Order(2)
    void driftAndGoalsAreFlaggedButTheTaxReminderWaitsForFebruary() throws Exception {
        alerts.run(DECEMBER);
        List<String> a = types(admin), m = types(member);
        assertThat(a).contains("ALLOCATION_DRIFT", "GOAL_BEHIND").doesNotContain("TAX_HARVEST");
        assertThat(m).contains("GOAL_BEHIND").doesNotContain("ALLOCATION_DRIFT");               // the target mix is the admins' business
        assertThat(titles(admin)).contains("Debt is 0% of your mix (target 100% ± 5%)");     // equity has no target, so only debt is off
    }

    @Test @Order(3)
    void inFebruaryUnusedAllowanceIsRemindedOncePerYear() throws Exception {
        var first = alerts.run(FEBRUARY);
        assertThat(types(admin)).contains("TAX_HARVEST");
        assertThat(titles(admin)).anyMatch(t -> t.equals("Asha has ₹1,25,000 of tax-free gains unused this year"));
        var again = alerts.run(FEBRUARY.plusDays(3));
        assertThat(again.created()).as("nothing new within the same month and year").isZero();
        assertThat(first.created()).isPositive();
    }

    @Test @Order(4)
    void theThresholdAndTheOffSwitchAreRespected() throws Exception {
        // The member raises the threshold above the gain available (50,000): no reminder next year.
        call(put("/api/v1/notifications/settings"), member, List.of(Map.of("type", "TAX_HARVEST", "inApp", true, "email", false, "threshold", 60000)), 200);
        call(put("/api/v1/notifications/settings"), admin, List.of(Map.of("type", "GOAL_BEHIND", "inApp", false, "email", false)), 200);
        int adminGoalsBefore = count(admin, "GOAL_BEHIND");
        alerts.run(FEBRUARY.plusYears(1));
        assertThat(count(member, "TAX_HARVEST")).isEqualTo(1);           // only last year's
        assertThat(count(admin, "TAX_HARVEST")).isEqualTo(2);            // admin's threshold is still 25,000
        assertThat(count(admin, "GOAL_BEHIND")).isEqualTo(adminGoalsBefore);
    }

    // ---------------------------------------------------------------- helpers

    private List<String> types(String tok) throws Exception {
        List<String> out = new ArrayList<>();
        for (JsonNode n : call(get("/api/v1/notifications?size=100"), tok, null, 200).get("items")) out.add(n.get("type").asText());
        return out;
    }

    private List<String> titles(String tok) throws Exception {
        List<String> out = new ArrayList<>();
        for (JsonNode n : call(get("/api/v1/notifications?size=100"), tok, null, 200).get("items")) out.add(n.get("title").asText());
        return out;
    }

    private int count(String tok, String type) throws Exception { return (int) types(tok).stream().filter(type::equals).count(); }

    private String signUp(String email, String family) throws Exception {
        call(post("/api/v1/auth/register"), null, Map.of("email", email, "password", PW, "fullName", "T", "householdName", family, "acceptTerms", true), 201);
        return login(email);
    }

    private String login(String email) throws Exception {
        return call(post("/api/v1/auth/login"), null, Map.of("email", email, "password", PW), 200).get("accessToken").asText();
    }

    private JsonNode call(MockHttpServletRequestBuilder b, String tok, Object body, int expected) throws Exception {
        if (tok != null) b = b.header("Authorization", "Bearer " + tok);
        if (body != null) b = b.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        var res = mvc.perform(b).andReturn().getResponse();
        assertThat(res.getStatus()).as(res.getContentAsString()).isEqualTo(expected);
        String c = res.getContentAsString(StandardCharsets.UTF_8);
        return c.isBlank() ? json.nullNode() : json.readTree(c);
    }
}
