package com.familywealth.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/**
 * Import pipeline end to end against PostgreSQL: preview, position simulation, all-or-nothing
 * commit through the shared posting service, duplicate detection, holdings reconciliation and undo.
 * Skipped automatically when Docker is not available.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ImportApiIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    static String token;
    static long self, demat, firstJob;

    static final String TEMPLATE_CSV = """
            member,account,type,trade_date,symbol,exchange,quantity,price,charges,external_reference
            Self,Self Demat,BUY,10/01/2024,INFY,NSE,10,1000,20,A1
            Self,Self Demat,BUY,10/02/2024,INFY,NSE,5,1200,10,A2
            Self,Self Demat,SELL,01/03/2024,INFY,NSE,20,1300,15,A3
            Self,Self Demat,BUY,05/03/2024,NOTLISTED,NSE,1,10,0,A4
            """;

    @Test @Order(1)
    void bootstrap() throws Exception {
        call(post("/api/v1/auth/register"), null, Map.of("email", "admin@example.test", "password", "Admin-Pass-123", "fullName", "Admin", "acceptTerms", true), 201);
        token = call(post("/api/v1/auth/login"), null, Map.of("email", "admin@example.test", "password", "Admin-Pass-123"), 200).get("accessToken").asText();
        self = call(post("/api/v1/family-members"), token, Map.of("fullName", "Self", "relationship", "SELF"), 201).get("id").asLong();
        demat = call(post("/api/v1/accounts"), token, Map.of("name", "Self Demat", "accountType", "DEMAT",
                "owners", new Object[]{Map.of("familyMemberId", self, "role", "PRIMARY")}), 201).get("id").asLong();
        call(post("/api/v1/instruments"), token, Map.of("assetType", "STOCK", "name", "Infosys Ltd", "symbol", "INFY", "exchange", "NSE"), 201);
    }

    @Test @Order(2)
    void previewFlagsOversellAndUnknownInstrumentWithoutTouchingTheLedger() throws Exception {
        JsonNode job = upload(TEMPLATE_CSV, Map.of("preset", "TEMPLATE"));
        firstJob = job.get("id").asLong();
        assertThat(job.get("status").asText()).isEqualTo("READY");
        assertThat(job.get("statusCounts").get("VALID").asInt()).isEqualTo(2);
        assertThat(job.get("statusCounts").get("INVALID").asInt()).isEqualTo(2);
        JsonNode invalid = call(get("/api/v1/imports/" + firstJob + "/records?status=INVALID"), token, null, 200).get("content");
        assertThat(invalid.toString()).contains("UNKNOWN_INSTRUMENT").contains("INSUFFICIENT");
        assertThat(call(get("/api/v1/transactions"), token, null, 200).get("totalElements").asInt()).isZero();
    }

    @Test @Order(3)
    void commitPostsValidRowsThroughTheLedger() throws Exception {
        JsonNode job = call(post("/api/v1/imports/" + firstJob + "/commit"), token, null, 200);
        assertThat(job.get("status").asText()).isEqualTo("COMPLETED_WITH_ERRORS");
        assertThat(job.get("importedRecords").asInt()).isEqualTo(2);
        JsonNode txns = call(get("/api/v1/transactions"), token, null, 200).get("content");
        assertThat(txns.size()).isEqualTo(2);
        assertThat(txns.get(0).get("source").asText()).isEqualTo("IMPORT_CSV");
        assertThat(holdingQty()).isEqualTo("15");
        // committing twice is impossible
        call(post("/api/v1/imports/" + firstJob + "/commit"), token, null, 422);
    }

    @Test @Order(4)
    void reuploadingTheSameFileFindsExactDuplicates() throws Exception {
        JsonNode job = upload(TEMPLATE_CSV, Map.of("preset", "TEMPLATE"));
        assertThat(job.get("statusCounts").get("DUPLICATE").asInt()).isEqualTo(2);
        assertThat(job.get("notices").toString()).contains("uploaded before");
        call(post("/api/v1/imports/" + job.get("id").asLong() + "/cancel"), token, null, 200);
    }

    @Test @Order(5)
    void similarRowNeedsADecisionBeforeCommit() throws Exception {
        String csv = """
                type,trade_date,symbol,quantity,price
                BUY,2024-01-10,INFY,10,1000
                BUY,2024-04-01,INFY,1,1500
                """;
        Map<String, Object> settings = new HashMap<>(Map.of("preset", "TEMPLATE", "defaultMemberId", self, "defaultAccountId", demat,
                "defaultExchange", "NSE"));
        JsonNode job = upload(csv, settings);
        long id = job.get("id").asLong();
        assertThat(job.get("pendingDecisions").asInt()).isEqualTo(1);
        assertThat(job.get("canCommit").asBoolean()).isFalse();
        call(post("/api/v1/imports/" + id + "/commit"), token, null, 422);

        long dupRow = call(get("/api/v1/imports/" + id + "/records?status=POSSIBLE_DUPLICATE"), token, null, 200).get("content").get(0).get("id").asLong();
        job = call(post("/api/v1/imports/" + id + "/decisions"), token, Map.of("decision", "SKIP", "recordIds", List.of(dupRow)), 200);
        assertThat(job.get("canCommit").asBoolean()).isTrue();
        job = call(post("/api/v1/imports/" + id + "/commit"), token, null, 200);
        assertThat(job.get("status").asText()).isEqualTo("COMPLETED");
        assertThat(holdingQty()).isEqualTo("16");
    }

    @Test @Order(6)
    void holdingsStatementReconcilesWithoutChangingTheLedger() throws Exception {
        String csv = """
                Instrument,Qty.,Avg. cost,Cur. val
                INFY,14,1000,21000
                """;
        JsonNode job = upload(csv, Map.of("preset", "HOLDINGS_STATEMENT", "defaultMemberId", self, "defaultAccountId", demat,
                "defaultExchange", "NSE"));
        assertThat(job.get("status").asText()).isEqualTo("RECONCILED");
        JsonNode results = call(get("/api/v1/imports/" + job.get("id").asLong() + "/reconciliation"), token, null, 200);
        assertThat(results.size()).isEqualTo(1);
        assertThat(results.get(0).get("status").asText()).isEqualTo("QUANTITY_MISMATCH");
        assertThat(results.get(0).get("difference").decimalValue()).isEqualByComparingTo("-2");
        assertThat(holdingQty()).isEqualTo("16");
        call(post("/api/v1/imports/" + job.get("id").asLong() + "/commit"), token, null, 422);
    }

    @Test @Order(7)
    void undoReversesImportedTransactionsAndLedgerStaysConsistent() throws Exception {
        JsonNode job = call(post("/api/v1/imports/" + firstJob + "/reverse"), token, Map.of("reason", "Wrong account"), 200);
        assertThat(job.get("status").asText()).isEqualTo("REVERSED");
        assertThat(holdingQty()).isEqualTo("1");
        assertThat(call(get("/api/v1/admin/holdings/reconciliation"), token, null, 200).size()).isZero();
    }

    // ---- helpers ----

    private String holdingQty() throws Exception {
        JsonNode h = call(get("/api/v1/portfolio/holdings?includeClosed=true&memberIds=" + self), token, null, 200).get(0);
        return h.get("quantity").decimalValue().stripTrailingZeros().toPlainString();
    }

    private JsonNode upload(String csv, Map<String, Object> settings) throws Exception {
        var res = mvc.perform(multipart("/api/v1/imports")
                        .file(new MockMultipartFile("file", "trades.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8)))
                        .file(new MockMultipartFile("settings", "", MediaType.APPLICATION_JSON_VALUE, json.writeValueAsBytes(settings)))
                        .header("Authorization", "Bearer " + token))
                .andReturn().getResponse();
        assertThat(res.getStatus()).as(res.getContentAsString()).isEqualTo(200);
        return json.readTree(res.getContentAsString());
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
