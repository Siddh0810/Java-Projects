package com.familywealth.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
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

/** The six Insights features end to end on a real database, including privacy between families. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {"app.security.registration-mode=OPEN", "app.security.auth-rate-limit-per-minute=1000"})
@Testcontainers(disabledWithoutDocker = true)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class InsightsIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    static final LocalDate TODAY = LocalDate.now();
    static String owner, other, reader;
    static long asha, account, infy, hdfc, fundA, fundB, debtFund, infyHolding, goal, disclosureA;

    @Test @Order(1)
    void aFamilyWithSharesAndFunds() throws Exception {
        owner = signUp("owner@example.test", "Shah family");
        asha = call(post("/api/v1/family-members"), owner, Map.of("fullName", "Asha", "relationship", "SELF"), 201).get("id").asLong();
        account = call(post("/api/v1/accounts"), owner, Map.of("name", "Broker", "accountType", "DEMAT",
                "owners", List.of(Map.of("familyMemberId", asha, "role", "PRIMARY"))), 201).get("id").asLong();
        infy = instrument(Map.of("assetType", "STOCK", "name", "Infosys Ltd", "symbol", "INFY", "exchange", "NSE", "isin", "INE009A01021"));
        hdfc = instrument(Map.of("assetType", "STOCK", "name", "HDFC Bank Ltd", "symbol", "HDFCBANK", "exchange", "NSE", "isin", "INE040A01034"));
        fundA = instrument(Map.of("assetType", "MUTUAL_FUND", "name", "Sample Flexi Cap Fund - Regular Plan - Growth", "schemeCode", "800001",
                "fundCategory", "FLEXI_CAP", "planType", "REGULAR"));
        fundB = instrument(Map.of("assetType", "MUTUAL_FUND", "name", "Sample Nifty Index Fund Direct Growth", "schemeCode", "800002",
                "fundCategory", "INDEX", "planType", "DIRECT"));
        debtFund = instrument(Map.of("assetType", "MUTUAL_FUND", "name", "Sample Short Duration Fund", "schemeCode", "800003", "fundCategory", "DEBT"));
        buy(infy, "2024-01-10", "100", "100000");          // long term by now
        buy(hdfc, TODAY.minusMonths(2).toString(), "10", "15000");   // short term
        buy(fundA, "2023-06-01", "1000", "50000");
        buy(fundB, "2025-01-01", "500", "50000");
        buy(debtFund, "2024-01-01", "1000", "20000");
        price(infy, "1500"); price(hdfc, "1600"); price(fundA, "80"); price(fundB, "120"); price(debtFund, "25");
        infyHolding = holdingId(infy);
    }

    @Test @Order(2)
    void lookThroughAndOverlapFromUploadedFundPortfolios() throws Exception {
        String fileA = """
                Portfolio of Sample Flexi Cap Fund as on 30-Nov-2026,,,
                Name of the Instrument,ISIN,Industry,% to Net Assets
                Infosys Limited,INE009A01021,IT - Software,20.00%
                HDFC Bank Ltd.,INE040A01034,Banks,30.00%
                TREPS,,,50.00%
                Grand Total,,,100.00%
                """;
        disclosureA = upload(fundA, fileA, 201).get("disclosure").get("id").asLong();
        upload(fundB, "name,isin,weight\nInfosys Ltd,INE009A01021,50\nReliance Industries Ltd,INE002A01018,50\n", 201);
        assertThat(upload(fundA, "just,some,columns\n1,2,3\n", 422).get("code").asText()).isEqualTo("DISCLOSURE_COLUMNS");
        upload(infy, "name,weight\nX,100\n", 422);                       // a share has no portfolio
        assertThat(call(get("/api/v1/insights/lookthrough/disclosures"), owner, null, 200).size()).isEqualTo(2);

        JsonNode e = call(get("/api/v1/insights/lookthrough/exposure"), owner, null, 200).get("result");
        // Infosys: 100 × 1500 direct + 20% of (1000 × 80) + 50% of (500 × 120) = 150000 + 16000 + 30000
        JsonNode infyRow = find(e.get("exposures"), "isin", "INE009A01021");
        assertThat(infyRow.get("value").decimalValue()).isEqualByComparingTo("196000");
        assertThat(infyRow.get("sources").size()).isEqualTo(3);
        // HDFC: 10 × 1600 direct + 30% of 80000
        assertThat(find(e.get("exposures"), "isin", "INE040A01034").get("value").decimalValue()).isEqualByComparingTo("40000");
        assertThat(e.get("notLookedThrough").toString()).contains("Short Duration");    // no file uploaded for it

        JsonNode o = call(get("/api/v1/insights/lookthrough/overlap"), owner, null, 200);
        assertThat(o.get("pairs").get(0).get("overlap").get("overlapPct").decimalValue()).isEqualByComparingTo("20");
    }

    @Test @Order(3)
    void taxHarvestingUsesTheAllowanceWithLongTermUnitsOnly() throws Exception {
        JsonNode t = call(get("/api/v1/insights/tax"), owner, null, 200);
        JsonNode m = t.get("members").get(0).get("result");
        assertThat(m.get("exemptionLeft").decimalValue()).isEqualByComparingTo("125000");
        // Infosys gain 50,000 and fund A gain 30,000 are long term; HDFC (two months old) must not be suggested.
        assertThat(m.get("suggestions").toString()).contains("Infosys").contains("Flexi Cap").doesNotContain("HDFC");
        assertThat(m.get("harvestedGain").decimalValue()).isEqualByComparingTo("90000");    // + index fund B (Jan 2025) gain 10,000
        assertThat(t.get("notes").toString()).contains("not tax advice");
    }

    @Test @Order(4)
    void allocationAgainstTheFamilyTarget() throws Exception {
        call(put("/api/v1/insights/allocation/targets"), owner, Map.of("targets", List.of(Map.of("assetClass", "EQUITY", "targetPct", 60),
                Map.of("assetClass", "DEBT", "targetPct", 30))), 422);                      // adds up to 90
        call(put("/api/v1/insights/allocation/targets"), owner, Map.of("targets", List.of(Map.of("assetClass", "EQUITY", "targetPct", 70, "bandPct", 5),
                Map.of("assetClass", "DEBT", "targetPct", 30, "bandPct", 5))), 200);
        JsonNode a = call(get("/api/v1/insights/allocation?newMoney=50000"), owner, null, 200).get("plan");
        JsonNode debt = find(a.get("rows"), "assetClass", "DEBT");
        // equity 150000 + 16000 + 80000 + 60000 = 306000; debt 25000 → debt is far under 30%
        assertThat(debt.get("value").decimalValue()).isEqualByComparingTo("25000");
        assertThat(debt.get("status").asText()).isEqualTo("UNDER");
        assertThat(debt.get("fromNewMoney").decimalValue()).isEqualByComparingTo("50000");     // all fresh money goes to debt
    }

    @Test @Order(5)
    void costCheckForRegularPlans() throws Exception {
        call(put("/api/v1/insights/costs/" + fundA), owner, Map.of("expenseRatioPct", "1.80", "directExpenseRatioPct", "0.80"), 204);
        call(put("/api/v1/insights/costs/" + infy), owner, Map.of("expenseRatioPct", "0.5"), 422);
        call(put("/api/v1/insights/costs/" + fundB), owner, Map.of("expenseRatioPct", "9"), 400);
        JsonNode c = call(get("/api/v1/insights/costs"), owner, null, 200);
        JsonNode a = find(c.get("funds"), "instrumentId", String.valueOf(fundA));
        assertThat(a.get("plan").asText()).isEqualTo("REGULAR");
        assertThat(a.get("annualCost").decimalValue()).isEqualByComparingTo("1440");          // 1.8% of 80000
        assertThat(a.get("extraPerYear").decimalValue()).isEqualByComparingTo("800");
        assertThat(a.get("extraOverYears").decimalValue()).isPositive();
        assertThat(c.get("missingTer").asInt()).isEqualTo(2);                                // fund B and the debt fund
    }

    @Test @Order(6)
    void goalsWithLinkedInvestments() throws Exception {
        call(post("/api/v1/insights/goals"), owner, Map.of("name", "Old goal", "targetAmount", "1000", "targetDate", TODAY.minusDays(1).toString()), 400);
        goal = call(post("/api/v1/insights/goals"), owner, Map.of("name", "Riya's education", "targetAmount", "2500000",
                "targetDate", TODAY.plusYears(9).toString()), 201).get("id").asLong();
        call(put("/api/v1/insights/goals/" + goal + "/links"), owner, Map.of("links", List.of(Map.of("kind", "HOLDING", "refId", infyHolding, "sharePct", 50))), 204);
        JsonNode g = call(get("/api/v1/insights/goals"), owner, null, 200).get("goals").get(0);
        assertThat(g.get("links").get(0).get("value").decimalValue()).isEqualByComparingTo("75000");   // half of 1,50,000
        assertThat(g.get("projection").get("status").asText()).isEqualTo("BEHIND");
        assertThat(g.get("projection").get("extraMonthlySip").decimalValue()).isPositive();
    }

    @Test @Order(7)
    void riskFromPriceHistoryAdjustedForSplits() throws Exception {
        // a year and a week of weekly prices for Infosys rising from 1000 to 1500
        for (int w = 53; w >= 1; w--) {
            jdbc.update("insert into market_prices (instrument_id, price_date, price, currency, price_type, quality_status, provider) values (?, ?, ?, 'INR', 'CLOSE', 'END_OF_DAY', 'TEST')",
                    infy, TODAY.minusWeeks(w), 1000 + (53 - w) * (500.0 / 53));
        }
        JsonNode r = call(get("/api/v1/insights/risk"), owner, null, 200);
        JsonNode i = find(r.get("holdings"), "instrumentId", String.valueOf(infy));
        assertThat(i.get("metrics").get("return1yPct").decimalValue().doubleValue()).isBetween(45.0, 55.0);
        assertThat(i.get("metrics").get("reliable").asBoolean()).isTrue();
        assertThat(r.get("notes").toString()).contains("Past returns do not predict");
    }

    @Test @Order(8)
    void anotherFamilyCannotSeeOrChangeAnyOfIt() throws Exception {
        other = signUp("other@example.test", "Mehta family");
        assertThat(call(get("/api/v1/insights/lookthrough/disclosures"), other, null, 200).size()).isZero();
        call(delete("/api/v1/insights/lookthrough/disclosures/" + disclosureA), other, null, 404);
        assertThat(call(get("/api/v1/insights/goals"), other, null, 200).get("goals").size()).isZero();
        call(put("/api/v1/insights/goals/" + goal), other, Map.of("name", "x", "targetAmount", "1", "targetDate", TODAY.plusYears(1).toString()), 404);
        call(delete("/api/v1/insights/goals/" + goal), other, null, 404);
        call(get("/api/v1/insights/exposure?memberIds=" + asha), other, null, 404);
        call(get("/api/v1/insights/lookthrough/exposure?memberIds=" + asha), other, null, 403);
        call(get("/api/v1/insights/tax?memberIds=" + asha), other, null, 403);
        assertThat(call(get("/api/v1/insights/allocation"), other, null, 200).get("targets").size()).isZero();
        assertThat(call(get("/api/v1/insights/costs"), other, null, 200).get("funds").size()).isZero();
        // linking someone else's holding to your own goal is refused
        long theirs = call(post("/api/v1/insights/goals"), other, Map.of("name", "Car", "targetAmount", "800000", "targetDate", TODAY.plusYears(3).toString()), 201).get("id").asLong();
        call(put("/api/v1/insights/goals/" + theirs + "/links"), other, Map.of("links", List.of(Map.of("kind", "HOLDING", "refId", infyHolding))), 404);
    }

    @Test @Order(9)
    void readOnlyUsersCanLookButNotChange() throws Exception {
        long r = call(post("/api/v1/admin/users"), owner, Map.of("email", "reader@example.test", "fullName", "Reader", "temporaryPassword", "Reader-Pass-123",
                "roles", List.of("READ_ONLY")), 201).get("id").asLong();
        call(put("/api/v1/admin/users/" + r + "/permissions"), owner, Map.of("permissions", List.of(Map.of("familyMemberId", asha, "canView", true, "canEdit", false))), 200);
        reader = login("reader@example.test", "Reader-Pass-123");
        call(get("/api/v1/insights/allocation"), reader, null, 200);
        call(put("/api/v1/insights/allocation/targets"), reader, Map.of("targets", List.of()), 403);
        call(post("/api/v1/insights/goals"), reader, Map.of("name", "x", "targetAmount", "1", "targetDate", TODAY.plusYears(1).toString()), 403);
        upload(reader, fundA, "name,weight\nX,100\n", 403);
    }

    @Test @Order(10)
    void aFamilyWithInsightDataCanStillBeDeleted() throws Exception {
        call(put("/api/v1/insights/allocation/targets"), other, Map.of("targets", List.of(Map.of("assetClass", "EQUITY", "targetPct", 100))), 200);
        call(post("/api/v1/household/delete"), other, Map.of("confirmName", "Mehta family", "password", "Insights-Pass-123"), 204);
        assertThat(jdbc.queryForObject("select count(*) from goals where name = 'Car'", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from goals where name = 'Riya''s education'", Integer.class)).isEqualTo(1);
    }

    /** Defects found in exploratory testing, kept fixed. */
    @Test @Order(11)
    void edgeCasesFoundInTesting() throws Exception {
        // Someone who sold everything this year still appears on the tax view, by name.
        long kiran = call(post("/api/v1/family-members"), owner, Map.of("fullName", "Kiran", "relationship", "SON"), 201).get("id").asLong();
        long kAcc = call(post("/api/v1/accounts"), owner, Map.of("name", "Kiran broker", "accountType", "DEMAT",
                "owners", List.of(Map.of("familyMemberId", kiran, "role", "PRIMARY"))), 201).get("id").asLong();
        call(post("/api/v1/transactions"), owner, Map.of("familyMemberId", kiran, "accountId", kAcc, "instrumentId", hdfc, "type", "BUY",
                "tradeDate", "2024-02-01", "quantity", "5", "grossAmount", "5000", "charges", "0"), 201);
        long kHolding = -1;
        for (JsonNode h : call(get("/api/v1/portfolio/holdings"), owner, null, 200)) if (h.get("familyMemberId").asLong() == kiran) kHolding = h.get("holdingId").asLong();
        long g = call(post("/api/v1/insights/goals"), owner, Map.of("name", "Kiran's bike", "targetAmount", "90000", "targetDate", TODAY.plusYears(2).toString()), 201).get("id").asLong();
        call(put("/api/v1/insights/goals/" + g + "/links"), owner, Map.of("links", List.of(Map.of("kind", "HOLDING", "refId", kHolding))), 204);
        call(post("/api/v1/transactions"), owner, Map.of("familyMemberId", kiran, "accountId", kAcc, "instrumentId", hdfc, "type", "SELL",
                "tradeDate", TODAY.minusDays(1).toString(), "quantity", "5", "grossAmount", "8000", "charges", "0"), 201);
        JsonNode tax = call(get("/api/v1/insights/tax?memberIds=" + kiran), owner, null, 200).get("members").get(0);
        assertThat(tax.get("memberName").asText()).isEqualTo("Kiran");
        assertThat(tax.get("result").get("realizedEquityLtcg").decimalValue()).isEqualByComparingTo("3000");

        // A holding sold after it was linked is shown as sold, not blamed on members the user cannot see; it cannot be linked again.
        JsonNode goals = call(get("/api/v1/insights/goals"), owner, null, 200);
        JsonNode bike = find(goals.get("goals"), "name", "Kiran's bike");
        assertThat(bike.get("links").get(0).get("note").asText()).isEqualTo("Sold: not counted");
        assertThat(goals.get("notes").toString()).doesNotContain("cannot see");
        assertThat(call(put("/api/v1/insights/goals/" + g + "/links"), owner, Map.of("links", List.of(Map.of("kind", "HOLDING", "refId", kHolding))), 422)
                .get("code").asText()).isEqualTo("HOLDING_CLOSED");

        // A loan is not savings for a goal.
        long loan = call(post("/api/v1/net-worth/items"), owner, Map.of("familyMemberId", asha, "category", "HOME_LOAN", "name", "Home loan",
                "currentValue", "2000000", "valueAsOf", TODAY.toString()), 201).get("id").asLong();
        assertThat(call(put("/api/v1/insights/goals/" + g + "/links"), owner, Map.of("links", List.of(Map.of("kind", "NET_WORTH", "refId", loan))), 422)
                .get("code").asText()).isEqualTo("NOT_AN_ASSET");

        // A weight that is not a percentage is refused with a reason (it used to surface as a database conflict).
        assertThat(upload(fundA, "name,weight\nHuge,1E10\n", 422).get("code").asText()).isEqualTo("DISCLOSURE_WEIGHT");
    }

    // ---------------------------------------------------------------- helpers

    private long instrument(Map<String, Object> body) throws Exception { return call(post("/api/v1/instruments"), owner, body, 201).get("id").asLong(); }

    private void buy(long instrumentId, String date, String qty, String gross) throws Exception {
        call(post("/api/v1/transactions"), owner, Map.of("familyMemberId", asha, "accountId", account, "instrumentId", instrumentId,
                "type", instrumentId == infy || instrumentId == hdfc ? "BUY" : "LUMP_SUM_PURCHASE",
                "tradeDate", date, "quantity", qty, "grossAmount", gross, "charges", "0"), 201);
    }

    private void price(long instrumentId, String price) throws Exception {
        call(post("/api/v1/market-data/manual-prices"), owner, Map.of("instrumentId", instrumentId, "priceDate", TODAY.toString(), "price", price), 201);
    }

    private long holdingId(long instrumentId) throws Exception {
        for (JsonNode h : call(get("/api/v1/portfolio/holdings"), owner, null, 200)) if (h.get("instrumentId").asLong() == instrumentId) return h.get("holdingId").asLong();
        throw new IllegalStateException("no holding");
    }

    private JsonNode upload(long fund, String csv, int expected) throws Exception { return upload(owner, fund, csv, expected); }

    private JsonNode upload(String tok, long fund, String csv, int expected) throws Exception {
        var res = mvc.perform(multipart("/api/v1/insights/lookthrough/disclosures")
                .file(new MockMultipartFile("file", "portfolio.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8)))
                .param("instrumentId", String.valueOf(fund)).param("asOf", TODAY.minusDays(10).toString())
                .header("Authorization", "Bearer " + tok)).andReturn().getResponse();
        assertThat(res.getStatus()).as(res.getContentAsString()).isEqualTo(expected);
        String c = res.getContentAsString(StandardCharsets.UTF_8);
        return c.isBlank() ? json.nullNode() : json.readTree(c);
    }

    private static JsonNode find(JsonNode list, String field, String value) {
        for (JsonNode n : list) if (value.equals(n.path(field).asText())) return n;
        throw new AssertionError("no " + field + "=" + value + " in " + list);
    }

    private String signUp(String email, String family) throws Exception {
        call(post("/api/v1/auth/register"), null, Map.of("email", email, "password", "Insights-Pass-123", "fullName", "T", "householdName", family, "acceptTerms", true), 201);
        return login(email, "Insights-Pass-123");
    }

    private String login(String email, String pw) throws Exception {
        return call(post("/api/v1/auth/login"), null, Map.of("email", email, "password", pw), 200).get("accessToken").asText();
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
