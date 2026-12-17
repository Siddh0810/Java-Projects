package com.familywealth.integration;

import com.familywealth.marketdata.MarketDataRunFinishedEvent;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Notification centre against PostgreSQL: preferences, who is told what, idempotent checks. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class NotificationIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired ApplicationEventPublisher events;
    static String admin, user;
    static long asha, ravi, fund, stock, accountA;
    static final LocalDate TODAY = LocalDate.now();

    @Test @Order(1)
    void setUp() throws Exception {
        call(post("/api/v1/auth/register"), null, Map.of("email", "admin@example.test", "password", "Admin-Pass-123", "fullName", "Admin", "acceptTerms", true), 201);
        admin = login("admin@example.test", "Admin-Pass-123");
        asha = call(post("/api/v1/family-members"), admin, Map.of("fullName", "Asha", "relationship", "SELF"), 201).get("id").asLong();
        ravi = call(post("/api/v1/family-members"), admin, Map.of("fullName", "Ravi", "relationship", "SPOUSE"), 201).get("id").asLong();
        // the user can see Asha only
        call(post("/api/v1/admin/users"), admin, Map.of("email", "asha@example.test", "fullName", "Asha", "temporaryPassword", "Asha-Pass-1234",
                "roles", new String[]{"FAMILY_MEMBER"}, "linkedMemberId", asha), 201);
        user = login("asha@example.test", "Asha-Pass-1234");
        accountA = account(asha);
        long accountR = account(ravi);
        fund = call(post("/api/v1/instruments"), admin, Map.of("assetType", "MUTUAL_FUND", "name", "Test Flexi Cap Fund", "schemeCode", "990010"), 201).get("id").asLong();
        stock = call(post("/api/v1/instruments"), admin, Map.of("assetType", "STOCK", "name", "Ravi Stock Ltd", "symbol", "RAVISTK", "exchange", "NSE"), 201).get("id").asLong();
        buy(asha, accountA, fund, "SIP_PURCHASE", "50", "5000");
        buy(ravi, accountR, stock, "BUY", "10", "2000");
        price(fund, TODAY.minusDays(1), "100");
        price(stock, TODAY.minusDays(1), "200");
    }

    @Test @Order(2)
    void settingsShowChannelsHonestlyAndValidate() throws Exception {
        JsonNode s = call(get("/api/v1/notifications/settings"), user, null, 200);
        assertThat(s.get("preferences").toString()).doesNotContain("PROVIDER_FAILURE");                 // administrators only
        Map<String, JsonNode> channels = new HashMap<>();
        s.get("channels").forEach(c -> channels.put(c.get("channel").asText(), c));
        assertThat(channels.get("IN_APP").get("available").asBoolean()).isTrue();
        assertThat(channels.get("EMAIL").get("available").asBoolean()).isFalse();
        assertThat(channels.get("EMAIL").get("detail").asText()).contains("SMTP_HOST");
        assertThat(channels.get("WHATSAPP").get("available").asBoolean()).isFalse();
        assertThat(call(put("/api/v1/notifications/settings"), user, List.of(Map.of("type", "DAILY_SUMMARY", "inApp", true, "email", true)), 422)
                .toString()).contains("EMAIL_NOT_CONFIGURED");
        call(put("/api/v1/notifications/settings"), user, List.of(Map.of("type", "STOCK_MOVEMENT", "inApp", true, "email", false, "threshold", "150")), 422);
        call(put("/api/v1/notifications/settings"), user, List.of(Map.of("type", "PROVIDER_FAILURE", "inApp", true, "email", false)), 422);
        JsonNode saved = call(put("/api/v1/notifications/settings"), user, List.of(
                Map.of("type", "STOCK_MOVEMENT", "inApp", true, "email", false, "threshold", "3"),
                Map.of("type", "NAV_UPDATE", "inApp", true, "email", false)), 200);
        assertThat(saved.get("preferences").toString()).contains("\"threshold\":3");
    }

    @Test @Order(3)
    void movesAreReportedOnlyToThoseWhoMaySeeThemAndOverTheirThreshold() throws Exception {
        price(fund, TODAY, "104");          // +4%: over Asha's 3%, under the admin's default 5%
        price(stock, TODAY, "220");         // +10%: Ravi's stock, which Asha cannot see

        String mine = call(get("/api/v1/notifications"), user, null, 200).get("items").toString();
        assertThat(mine).contains("Test Flexi Cap Fund rose 4.00%").contains("NAVs updated for 1 fund");
        assertThat(mine).doesNotContain("Ravi Stock");
        String admins = call(get("/api/v1/notifications"), admin, null, 200).get("items").toString();
        assertThat(admins).contains("Ravi Stock Ltd rose 10.00%").doesNotContain("Test Flexi Cap Fund rose").doesNotContain("NAVs updated");   // NAV off by default
        assertThat(call(get("/api/v1/notifications?type=STOCK_MOVEMENT"), user, null, 200).get("items").size()).isEqualTo(1);
    }

    @Test @Order(4)
    void dailyChecksAreIdempotent() throws Exception {
        var due = TODAY.plusDays(2);
        call(post("/api/v1/sips"), user, Map.of("familyMemberId", asha, "accountId", accountA, "instrumentId", fund, "amount", "5000",
                "frequency", "WEEKLY", "dayOfWeek", due.getDayOfWeek().getValue(), "startDate", TODAY.minusDays(30).toString()), 403);   // view-only user
        call(post("/api/v1/sips"), admin, Map.of("familyMemberId", asha, "accountId", accountA, "instrumentId", fund, "amount", "5000",
                "frequency", "WEEKLY", "dayOfWeek", due.getDayOfWeek().getValue(), "startDate", TODAY.minusDays(30).toString()), 201);
        call(post("/api/v1/notifications/run-checks"), user, null, 403);
        JsonNode first = call(post("/api/v1/notifications/run-checks"), admin, null, 200);
        assertThat(first.get("endOfDay").get("created").asInt()).isPositive();
        assertThat(first.get("sipReminders").get("created").asInt()).isEqualTo(2);                // Asha and the admin
        JsonNode again = call(post("/api/v1/notifications/run-checks"), admin, null, 200);
        assertThat(again.get("endOfDay").get("created").asInt()).isZero();
        assertThat(again.get("sipReminders").get("created").asInt()).isZero();
        String mine = call(get("/api/v1/notifications"), user, null, 200).get("items").toString();
        assertThat(mine).contains("Portfolio ₹").contains("SIP of ₹5,000 in Test Flexi Cap Fund due");
        assertThat(mine).doesNotContain("no current price");                                        // everything held is priced
    }

    @Test @Order(5)
    void refreshFailuresGoToAdministratorsOnly() throws Exception {
        events.publishEvent(new MarketDataRunFinishedEvent(999L, "PRICES", "PARTIAL", 5, 2, "ABC: provider timed out"));
        assertThat(call(get("/api/v1/notifications?type=PROVIDER_FAILURE"), admin, null, 200).get("items").get(0).get("title").asText())
                .contains("partly failed").contains("2 of 5");
        assertThat(call(get("/api/v1/notifications?type=PROVIDER_FAILURE"), user, null, 200).get("items").size()).isZero();
    }

    @Test @Order(6)
    void inboxIsPrivateAndCanBeCleared() throws Exception {
        long adminNote = call(get("/api/v1/notifications"), admin, null, 200).get("items").get(0).get("id").asLong();
        call(post("/api/v1/notifications/" + adminNote + "/read"), user, null, 404);
        assertThat(call(get("/api/v1/notifications"), user, null, 200).get("unread").asLong()).isPositive();
        call(post("/api/v1/notifications/read-all"), user, null, 200);
        assertThat(call(get("/api/v1/notifications"), user, null, 200).get("unread").asLong()).isZero();
        // switching a type off stops it without touching what was already received
        call(put("/api/v1/notifications/settings"), user, List.of(Map.of("type", "STOCK_MOVEMENT", "inApp", false, "email", false, "threshold", "3")), 200);
        price(fund, TODAY.plusDays(0), "120");
        assertThat(call(get("/api/v1/notifications?type=STOCK_MOVEMENT"), user, null, 200).get("items").size()).isEqualTo(1);
    }

    private long account(long member) throws Exception {
        return call(post("/api/v1/accounts"), admin, Map.of("name", "Acct " + member, "accountType", "DEMAT",
                "owners", new Object[]{Map.of("familyMemberId", member, "role", "PRIMARY")}), 201).get("id").asLong();
    }

    private void buy(long member, long account, long instrument, String type, String qty, String gross) throws Exception {
        call(post("/api/v1/transactions"), admin, Map.of("familyMemberId", member, "accountId", account, "instrumentId", instrument, "type", type,
                "tradeDate", TODAY.minusDays(10).toString(), "quantity", qty, "grossAmount", gross), 201);
    }

    private void price(long instrument, LocalDate d, String p) throws Exception {
        var b = post("/api/v1/market-data/manual-prices").header("Authorization", "Bearer " + admin).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("instrumentId", instrument, "priceDate", d.toString(), "price", p)));
        int status = mvc.perform(b).andReturn().getResponse().getStatus();
        assertThat(status).isIn(200, 201);
    }

    private String login(String email, String password) throws Exception {
        return call(post("/api/v1/auth/login"), null, Map.of("email", email, "password", password), 200).get("accessToken").asText();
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
