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

/** Planners on the family's own figures: what-if falls, loans from Net Worth, retirement; validation and privacy. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {"app.security.registration-mode=OPEN", "app.security.auth-rate-limit-per-minute=1000"})
@Testcontainers(disabledWithoutDocker = true)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class PlannerIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    static final String PW = "Planner-Pass-123";
    static String admin, other;
    static long asha, loan;

    @Test @Order(1)
    void whatIfSharesFallButTheDepositDoesNot() throws Exception {
        admin = signUp("admin@pl.test", "Planner family");
        asha = call(post("/api/v1/family-members"), admin, Map.of("fullName", "Asha", "relationship", "SELF"), 201).get("id").asLong();
        long acc = call(post("/api/v1/accounts"), admin, Map.of("name", "Demat", "accountType", "DEMAT", "owners", List.of(Map.of("familyMemberId", asha, "role", "PRIMARY"))), 201).get("id").asLong();
        long infy = call(post("/api/v1/instruments"), admin, Map.of("assetType", "STOCK", "name", "Infosys Ltd", "symbol", "INFY", "exchange", "NSE", "isin", "INE009A01021"), 201).get("id").asLong();
        call(post("/api/v1/transactions"), admin, Map.of("familyMemberId", asha, "accountId", acc, "instrumentId", infy, "type", "BUY", "tradeDate", "2024-01-10",
                "quantity", "100", "grossAmount", "100000", "charges", "0"), 201);
        call(post("/api/v1/market-data/manual-prices"), admin, Map.of("instrumentId", infy, "priceDate", LocalDate.now().toString(), "price", "1500"), 201);
        long fd = call(post("/api/v1/net-worth/items"), admin, Map.of("familyMemberId", asha, "category", "FIXED_DEPOSIT", "name", "FD", "currentValue", "50000",
                "valueAsOf", LocalDate.now().toString()), 201).get("id").asLong();
        loan = call(post("/api/v1/net-worth/items"), admin, Map.of("familyMemberId", asha, "category", "HOME_LOAN", "name", "Home loan", "currentValue", "3000000",
                "valueAsOf", LocalDate.now().toString(), "emi", "26035"), 201).get("id").asLong();      // Net Worth keeps no rate for loans
        long goal = call(post("/api/v1/insights/goals"), admin, Map.of("name", "Car", "targetAmount", "200000", "targetDate", LocalDate.now().plusYears(2).toString()), 201).get("id").asLong();
        long holding = call(get("/api/v1/portfolio/holdings"), admin, null, 200).get(0).get("holdingId").asLong();
        call(put("/api/v1/insights/goals/" + goal + "/links"), admin, Map.of("links", List.of(Map.of("kind", "HOLDING", "refId", holding), Map.of("kind", "NET_WORTH", "refId", fd))), 204);

        JsonNode w = call(get("/api/v1/planners/what-if?equity=20"), admin, null, 200);
        assertThat(w.get("netWorthBefore").decimalValue()).isEqualByComparingTo("-2800000");          // 1,50,000 + 50,000 − 30,00,000
        assertThat(w.get("change").decimalValue()).isEqualByComparingTo("-30000");                     // 20% of 1,50,000
        assertThat(w.get("netWorthAfter").decimalValue()).isEqualByComparingTo("-2830000");
        JsonNode g = w.get("goals").get(0);
        assertThat(g.get("corpusBefore").decimalValue()).isEqualByComparingTo("200000");
        assertThat(g.get("corpusAfter").decimalValue()).isEqualByComparingTo("170000");                 // only the shares fell
        assertThat(g.get("statusAfter").asText()).isEqualTo("BEHIND");
        call(get("/api/v1/planners/what-if?equity=150"), admin, null, 400);
        assertThat(call(get("/api/v1/planners/what-if?equity=-10"), admin, null, 200).get("change").decimalValue()).isEqualByComparingTo("15000");
    }

    @Test @Order(2)
    void loansComeFromNetWorthAndPrepaymentIsWorkedOut() throws Exception {
        JsonNode loans = call(get("/api/v1/planners/loans"), admin, null, 200);
        assertThat(loans.size()).isEqualTo(1);
        assertThat(loans.get(0).get("emi").decimalValue()).isEqualByComparingTo("26035");
        JsonNode p = call(post("/api/v1/planners/loan"), admin, Map.of("outstanding", "3000000", "annualRatePct", "8.5", "emi", "26035", "prepayment", "500000"), 200);
        assertThat(p.get("result").get("monthsSaved").asInt()).isEqualTo(78);
        assertThat(p.get("notes").toString()).contains("80C");
        call(post("/api/v1/planners/loan"), admin, Map.of("outstanding", "100000", "annualRatePct", "8.5", "emi", "5000", "prepayment", "200000"), 422);
        call(post("/api/v1/planners/loan"), admin, Map.of("outstanding", "100000", "annualRatePct", "80", "emi", "5000", "prepayment", "0"), 400);
        JsonNode low = call(post("/api/v1/planners/loan"), admin, Map.of("outstanding", "1000000", "annualRatePct", "12", "emi", "5000", "prepayment", "0"), 200);
        assertThat(low.get("result").get("better").asText()).isEqualTo("EMI_TOO_LOW");
    }

    @Test @Order(3)
    void retirementStartsFromInvestableAssetsAndChecksTheAges() throws Exception {
        JsonNode start = call(get("/api/v1/planners/retirement/start"), admin, null, 200);
        assertThat(start.get("corpus").decimalValue()).isEqualByComparingTo("200000");
        Map<String, Object> req = new HashMap<>(Map.of("currentAge", 35, "retireAge", 60, "lifeExpectancy", 85, "monthlyExpense", "50000", "inflationPct", "6",
                "returnBeforePct", "11", "returnAfterPct", "7", "corpus", "2000000", "monthlySip", "20000"));
        JsonNode r = call(post("/api/v1/planners/retirement"), admin, req, 200);
        assertThat(r.get("plan").get("extraMonthlySip").decimalValue().doubleValue()).isBetween(799.0, 801.0);
        assertThat(r.get("retireEarlier").get("shortfall").decimalValue()).isGreaterThan(r.get("plan").get("shortfall").decimalValue());
        assertThat(r.get("retireLater").get("shortfall").decimalValue()).isLessThan(r.get("plan").get("shortfall").decimalValue());
        req.put("retireAge", 30);
        call(post("/api/v1/planners/retirement"), admin, req, 422);
        req.put("retireAge", 60); req.put("lifeExpectancy", 55);
        call(post("/api/v1/planners/retirement"), admin, req, 422);                  // dies before retiring
        req.put("lifeExpectancy", 120);
        call(post("/api/v1/planners/retirement"), admin, req, 400);                  // outside the allowed range
    }

    @Test @Order(4)
    void anotherFamilySeesNoneOfIt() throws Exception {
        other = signUp("other@pl.test", "Other family");
        assertThat(call(get("/api/v1/planners/loans"), other, null, 200).size()).isZero();
        assertThat(call(get("/api/v1/planners/retirement/start"), other, null, 200).get("corpus").decimalValue()).isEqualByComparingTo("0");
        call(get("/api/v1/planners/what-if?memberIds=" + asha), other, null, 403);
        call(get("/api/v1/planners/loans?memberIds=" + asha), other, null, 403);
        call(get("/api/v1/planners/loans"), null, null, 401);
    }

    // ---------------------------------------------------------------- helpers

    private String signUp(String email, String family) throws Exception {
        call(post("/api/v1/auth/register"), null, Map.of("email", email, "password", PW, "fullName", "T", "householdName", family, "acceptTerms", true), 201);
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
