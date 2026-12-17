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

/** SIP plans against PostgreSQL: detection from history, matching, recording, pause/resume/stop. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class SipIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    static String token;
    static long member, account, fund, plan;
    /** Three paid instalments on the 5th, then one not paid (always 20+ days overdue). */
    static final LocalDate FIRST = LocalDate.now().minusMonths(4).withDayOfMonth(5);
    static final LocalDate UNPAID = FIRST.plusMonths(3);

    @Test @Order(1)
    void setUp() throws Exception {
        call(post("/api/v1/auth/register"), Map.of("email", "admin@example.test", "password", "Admin-Pass-123", "fullName", "Admin", "acceptTerms", true), 201);
        token = call(post("/api/v1/auth/login"), Map.of("email", "admin@example.test", "password", "Admin-Pass-123"), 200).get("accessToken").asText();
        member = call(post("/api/v1/family-members"), Map.of("fullName", "Self", "relationship", "SELF"), 201).get("id").asLong();
        account = call(post("/api/v1/accounts"), Map.of("name", "MF account", "accountType", "MUTUAL_FUND_FOLIO",
                "owners", new Object[]{Map.of("familyMemberId", member, "role", "PRIMARY")}), 201).get("id").asLong();
        fund = call(post("/api/v1/instruments"), Map.of("assetType", "MUTUAL_FUND", "name", "Test Flexi Cap Direct Growth", "schemeCode", "999001"), 201).get("id").asLong();
        for (int i = 0; i < 3; i++) {
            call(post("/api/v1/transactions"), Map.of("familyMemberId", member, "accountId", account, "instrumentId", fund, "type", "SIP_PURCHASE",
                    "tradeDate", FIRST.plusMonths(i).plusDays(i).toString(), "quantity", "10", "grossAmount", "2000"), 201);
        }
    }

    @Test @Order(2)
    void spotsTheSipInHistory() throws Exception {
        JsonNode o = call(get("/api/v1/sips"), null, 200);
        assertThat(o.get("plans").size()).isZero();
        JsonNode s = o.get("suggestions").get(0);
        assertThat(s.get("instrumentId").asLong()).isEqualTo(fund);
        assertThat(s.get("purchases").asInt()).isEqualTo(3);
        assertThat(s.get("amount").decimalValue()).isEqualByComparingTo("2000");
        assertThat(s.get("dayOfMonth").asInt()).isEqualTo(5);
    }

    @Test @Order(3)
    void createdPlanMatchesPurchases() throws Exception {
        call(post("/api/v1/sips"), planBody("WEEKLY"), 422);                         // weekly needs a weekday
        plan = call(post("/api/v1/sips"), planBody("MONTHLY"), 201).get("id").asLong();
        JsonNode o = call(get("/api/v1/sips"), null, 200);
        assertThat(o.get("suggestions").size()).isZero();                           // now tracked
        assertThat(o.get("monthlyCommitment").decimalValue()).isEqualByComparingTo("2000");
        JsonNode p = o.get("plans").get(0);
        assertThat(p.get("paid").asInt()).isEqualTo(3);
        assertThat(p.get("missed").asInt()).isGreaterThanOrEqualTo(1);
        assertThat(p.get("investedThroughPlan").decimalValue()).isEqualByComparingTo("6000");
        assertThat(o.get("attention").toString()).contains(UNPAID.toString());
    }

    @Test @Order(4)
    void recordingAnInstalmentPostsOnePurchase() throws Exception {
        Map<String, Object> body = Map.of("dueDate", UNPAID.toString(), "tradeDate", UNPAID.plusDays(1).toString(), "amount", "2000", "units", "9.8");
        JsonNode r = call(post("/api/v1/sips/" + plan + "/record"), body, 201);
        assertThat(r.get("transaction").get("type").asText()).isEqualTo("SIP_PURCHASE");
        call(post("/api/v1/sips/" + plan + "/record"), body, 200);                // a double click is not a second purchase
        JsonNode p = call(get("/api/v1/sips/" + plan), null, 200);
        assertThat(p.get("paid").asInt()).isEqualTo(4);
        JsonNode hist = call(get("/api/v1/sips/" + plan + "/instalments"), null, 200);
        assertThat(hist.get(3).get("status").asText()).isEqualTo("PAID");
    }

    @Test @Order(5)
    void pauseResumeStopDelete() throws Exception {
        assertThat(call(post("/api/v1/sips/" + plan + "/pause"), null, 200).get("status").asText()).isEqualTo("PAUSED");
        call(post("/api/v1/sips/" + plan + "/pause"), null, 422);
        assertThat(call(post("/api/v1/sips/" + plan + "/resume"), null, 200).get("status").asText()).isEqualTo("ACTIVE");
        JsonNode stopped = call(post("/api/v1/sips/" + plan + "/stop"), null, 200);
        assertThat(stopped.get("status").asText()).isEqualTo("STOPPED");
        assertThat(stopped.hasNonNull("nextDue")).isFalse();
        assertThat(call(get("/api/v1/sips"), null, 200).get("monthlyCommitment").decimalValue()).isEqualByComparingTo("0");
        call(delete("/api/v1/sips/" + plan), null, 204);
        call(get("/api/v1/sips/" + plan), null, 404);
        assertThat(call(get("/api/v1/transactions?memberIds=" + member), null, 200).toString()).contains("SIP instalment due");  // ledger untouched
    }

    private Map<String, Object> planBody(String frequency) {
        Map<String, Object> m = new HashMap<>(Map.of("familyMemberId", member, "accountId", account, "instrumentId", fund, "amount", "2000",
                "frequency", frequency, "startDate", FIRST.toString()));
        if (!frequency.equals("WEEKLY")) m.put("dayOfMonth", 5);
        return m;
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
