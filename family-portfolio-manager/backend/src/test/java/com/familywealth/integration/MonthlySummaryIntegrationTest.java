package com.familywealth.integration;

import com.familywealth.insights.summary.MonthlySummaryService;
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
import java.time.YearMonth;
import java.time.format.TextStyle;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** The monthly family summary: content, privacy per person, once a month, and that a missing mail server does not stop it. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {"app.security.registration-mode=OPEN", "app.security.auth-rate-limit-per-minute=1000"})
@Testcontainers(disabledWithoutDocker = true)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class MonthlySummaryIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired MonthlySummaryService monthly;
    static final String PW = "Summary-Pass-123";
    static final LocalDate TODAY = LocalDate.now();
    static String admin, member;

    @Test @Order(1)
    void setUp() throws Exception {
        admin = signUp("admin@ms.test", "Summary family");
        long asha = call(post("/api/v1/family-members"), admin, Map.of("fullName", "Asha", "relationship", "SELF"), 201).get("id").asLong();
        long ravi = call(post("/api/v1/family-members"), admin, Map.of("fullName", "Ravi", "relationship", "SPOUSE"), 201).get("id").asLong();
        long acc = call(post("/api/v1/accounts"), admin, Map.of("name", "Folios", "accountType", "MUTUAL_FUND_FOLIO", "owners", List.of(Map.of("familyMemberId", asha, "role", "PRIMARY"))), 201).get("id").asLong();
        long fund = call(post("/api/v1/instruments"), admin, Map.of("assetType", "MUTUAL_FUND", "name", "QA Index Fund", "schemeCode", "990001", "fundCategory", "INDEX"), 201).get("id").asLong();
        call(post("/api/v1/transactions"), admin, Map.of("familyMemberId", asha, "accountId", acc, "instrumentId", fund, "type", "LUMP_SUM_PURCHASE",
                "tradeDate", "2024-01-10", "quantity", "1000", "grossAmount", "100000", "charges", "0"), 201);
        call(post("/api/v1/market-data/manual-prices"), admin, Map.of("instrumentId", fund, "priceDate", TODAY.toString(), "price", "150"), 201);
        // A SIP whose instalment last month was never paid.
        call(post("/api/v1/sips"), admin, Map.of("familyMemberId", asha, "accountId", acc, "instrumentId", fund, "amount", "5000", "frequency", "MONTHLY",
                "dayOfMonth", 5, "startDate", TODAY.minusMonths(2).withDayOfMonth(1).toString()), 201);
        call(post("/api/v1/net-worth/items"), admin, Map.of("familyMemberId", asha, "category", "FIXED_DEPOSIT", "name", "Asha QA FD", "principal", "200000",
                "interestRatePct", "7", "startDate", TODAY.minusYears(1).toString(), "maturityDate", TODAY.plusDays(20).toString(), "compounding", "QUARTERLY"), 201);
        call(put("/api/v1/insights/allocation/targets"), admin, Map.of("targets", List.of(Map.of("assetClass", "DEBT", "targetPct", 100))), 200);
        call(post("/api/v1/insights/goals"), admin, Map.of("name", "World trip", "targetAmount", "9000000", "targetDate", TODAY.plusYears(3).toString()), 201);
        long u = call(post("/api/v1/admin/users"), admin, Map.of("email", "r@ms.test", "fullName", "Ravi user", "temporaryPassword", PW, "roles", List.of("FAMILY_MEMBER")), 201).get("id").asLong();
        call(put("/api/v1/admin/users/" + u + "/permissions"), admin, Map.of("permissions", List.of(Map.of("familyMemberId", ravi, "canView", true, "canEdit", true))), 200);
        member = login("r@ms.test");
    }

    @Test @Order(2)
    void thePreviewSaysWhatHappenedAndWhatIsComing() throws Exception {
        JsonNode s = call(get("/api/v1/insights/monthly-summary"), admin, null, 200);
        YearMonth last = YearMonth.from(TODAY).minusMonths(1);
        assertThat(s.get("month").asText()).isEqualTo(last.getMonth().getDisplayName(TextStyle.FULL, Locale.ENGLISH) + " " + last.getYear());
        assertThat(s.get("sipsMissed").asInt()).isEqualTo(1);
        assertThat(s.get("maturing").get(0).get("name").asText()).isEqualTo("Asha QA FD");
        assertThat(s.get("goalsBehind").asInt()).isZero();                 // nothing linked: "nothing set aside", not behind
        assertThat(s.get("mixOff").toString()).contains("Debt 59% (target 100%)");          // the FD is debt; the fund is equity
        String text = s.get("text").asText();
        assertThat(text).contains("Net worth ₹").contains("1 missed (QA Index Fund (Asha))").contains("Maturing in the next 60 days: Asha QA FD")
                .contains("Asset mix off target").contains("not advice");
        assertThat(text.length()).isLessThanOrEqualTo(1000);
    }

    @Test @Order(3)
    void eachPersonGetsOnlyWhatTheyMaySeeOnceAMonth() throws Exception {
        int sent = monthly.sendAll(TODAY);
        assertThat(sent).isEqualTo(2);
        assertThat(monthly.sendAll(TODAY.plusDays(1))).as("same month again").isZero();
        JsonNode adminInbox = call(get("/api/v1/notifications?type=MONTHLY_SUMMARY"), admin, null, 200).get("items");
        assertThat(adminInbox.size()).isEqualTo(1);
        assertThat(adminInbox.get(0).get("title").asText()).startsWith("Your family in ");
        assertThat(adminInbox.get(0).get("body").asText()).contains("Asha QA FD");
        assertThat(adminInbox.get(0).get("emailed").asBoolean()).as("no mail server in tests: shown in the app only").isFalse();
        String memberBody = call(get("/api/v1/notifications?type=MONTHLY_SUMMARY"), member, null, 200).get("items").get(0).get("body").asText();
        assertThat(memberBody).doesNotContain("Asha").doesNotContain("QA Index Fund").contains("Net worth ₹0");
        // Switched off: nothing next month.
        call(put("/api/v1/notifications/settings"), member, List.of(Map.of("type", "MONTHLY_SUMMARY", "inApp", false, "email", false)), 200);
        assertThat(monthly.sendAll(TODAY.plusMonths(1))).isEqualTo(1);
    }

    // ---------------------------------------------------------------- helpers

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
