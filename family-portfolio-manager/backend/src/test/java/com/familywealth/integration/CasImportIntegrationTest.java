package com.familywealth.integration;

import com.familywealth.importer.CasSamples;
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

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** A CAMS / KFintech CAS PDF through the normal import: unlock, review, commit, holdings, duplicates on a second upload. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {"app.security.registration-mode=OPEN", "app.security.auth-rate-limit-per-minute=1000"})
@Testcontainers(disabledWithoutDocker = true)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class CasImportIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired com.familywealth.storage.FileStorage storage;
    static String token;
    static long member, account, firstJob;
    static byte[] pdf;

    @Test @Order(1)
    void aProtectedStatementNeedsItsPassword() throws Exception {
        call(post("/api/v1/auth/register"), null, Map.of("email", "cas@example.test", "password", "Cas-Import-Pass-1", "fullName", "T",
                "householdName", "CAS family", "acceptTerms", true), 201);
        token = call(post("/api/v1/auth/login"), null, Map.of("email", "cas@example.test", "password", "Cas-Import-Pass-1"), 200).get("accessToken").asText();
        member = call(post("/api/v1/family-members"), token, Map.of("fullName", "QA Investor", "relationship", "SELF"), 201).get("id").asLong();
        account = call(post("/api/v1/accounts"), token, Map.of("name", "MF folios", "accountType", "MUTUAL_FUND_FOLIO",
                "owners", List.of(Map.of("familyMemberId", member, "role", "PRIMARY"))), 201).get("id").asLong();
        for (String[] f : new String[][]{{"QA Flexi Cap Fund - Regular Growth", "INF000QA0011"}, {"QA Liquid Fund Direct Growth", "INF000QB0029"},
                {"QA Hybrid Fund - Direct IDCW", "INF000QC0037"}}) {
            call(post("/api/v1/instruments"), token, Map.of("assetType", "MUTUAL_FUND", "name", f[0], "isin", f[1]), 201);
        }
        pdf = CasSamples.pdf(CasSamples.TEXT, CasSamples.PASSWORD);
        assertThat(upload(pdf, settings(null), 422).get("code").asText()).isEqualTo("PDF_PASSWORD");
        assertThat(upload(pdf, settings("wrong"), 422).get("message").asText()).contains("did not open");
        assertThat(upload(pdf, Map.of("preset", "CAS_PDF", "pdfPassword", CasSamples.PASSWORD), 422).get("code").asText()).isEqualTo("CAS_DEFAULTS");
        assertThat(upload(pdf, Map.of("preset", "TEMPLATE", "defaultMemberId", member, "defaultAccountId", account), 422).get("code").asText())
                .isEqualTo("PDF_NOT_SUPPORTED");
        assertThat(upload("type,trade_date\n".getBytes(), settings(CasSamples.PASSWORD), 422).get("code").asText()).isEqualTo("PDF_REQUIRED");
    }

    @Test @Order(2)
    void theStatementIsReviewedLikeAnyImportAndNeverKeepsThePassword() throws Exception {
        JsonNode job = upload(pdf, settings(CasSamples.PASSWORD), 200);
        firstJob = job.get("id").asLong();
        assertThat(job.get("fileFormat").asText()).isEqualTo("PDF");
        assertThat(job.get("totalRecords").asInt()).isEqualTo(10);
        assertThat(job.get("notices").toString()).contains("Read 10 transaction(s) in 3 scheme(s)").contains("was reversed")
                .contains("10 units bought earlier");
        // The liquid fund's units came from before this statement, so its switch-out and redemption cannot be posted yet.
        JsonNode invalid = call(get("/api/v1/imports/" + firstJob + "/records?status=INVALID"), token, null, 200).get("content");
        assertThat(invalid.size()).isEqualTo(2);
        invalid.forEach(r -> assertThat(r.toString()).contains("INF000QB0029"));
        // The unlocked statement is kept encrypted on disk, and can still be read back to check the import again.
        String key = jdbc.queryForObject("select storage_key from import_files where import_job_id = ?", String.class, firstJob);
        byte[] onDisk = storage.read(key);
        assertThat(new String(onDisk, 0, 10, StandardCharsets.US_ASCII)).isEqualTo("FWIMPENC1:");
        assertThat(new String(onDisk, StandardCharsets.ISO_8859_1)).doesNotContain("%PDF").doesNotContain("QA Investor").doesNotContain("Folio");
        assertThat(call(post("/api/v1/imports/" + firstJob + "/revalidate"), token, null, 200).get("totalRecords").asInt()).isEqualTo(10);
        for (String table : List.of("import_jobs", "import_files", "audit_logs", "import_records")) {
            assertThat(jdbc.queryForObject("select count(*) from " + table + " t where t::text like ?", Integer.class, "%" + CasSamples.PASSWORD + "%"))
                    .as("password stored in " + table).isZero();
        }
    }

    @Test @Order(3)
    void committingGivesTheStatementsClosingUnits() throws Exception {
        JsonNode job = call(post("/api/v1/imports/" + firstJob + "/commit"), token, null, 200);
        assertThat(job.get("status").asText()).isEqualTo("COMPLETED_WITH_ERRORS");
        Map<String, BigDecimal> units = new HashMap<>();
        for (JsonNode h : call(get("/api/v1/portfolio/holdings?memberIds=" + member), token, null, 200)) {
            units.put(h.get("instrumentName").asText(), h.get("quantity").decimalValue());
        }
        assertThat(units.get("QA Flexi Cap Fund - Regular Growth")).isEqualByComparingTo("150");
        assertThat(units.get("QA Hybrid Fund - Direct IDCW")).isEqualByComparingTo("206");
        assertThat(jdbc.queryForObject("select count(*) from ledger_transactions where txn_type = 'STAMP_DUTY'", Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from ledger_transactions where txn_type = 'SIP_PURCHASE'", Integer.class)).isEqualTo(2);
    }

    @Test @Order(4)
    void theSameStatementAgainIsFlaggedNotDoubled() throws Exception {
        JsonNode again = upload(pdf, settings(CasSamples.PASSWORD), 200);
        assertThat(again.get("notices").toString()).contains("This exact file was uploaded before");
        assertThat(again.get("duplicateRecords").asInt()).isGreaterThanOrEqualTo(8);
        // Every row is already in the ledger (or invalid as before), so there is nothing to commit.
        assertThat(call(post("/api/v1/imports/" + again.get("id").asLong() + "/commit"), token, null, 422).get("code").asText()).isEqualTo("NOTHING_TO_IMPORT");
        JsonNode h = call(get("/api/v1/portfolio/holdings?memberIds=" + member), token, null, 200);
        h.forEach(x -> { if (x.get("instrumentName").asText().startsWith("QA Flexi")) assertThat(x.get("quantity").decimalValue()).isEqualByComparingTo("150"); });
    }

    // ---------------------------------------------------------------- helpers

    private Map<String, Object> settings(String password) {
        Map<String, Object> m = new HashMap<>(Map.of("preset", "CAS_PDF", "defaultMemberId", member, "defaultAccountId", account));
        if (password != null) m.put("pdfPassword", password);
        return m;
    }

    private JsonNode upload(byte[] file, Map<String, Object> settings, int expected) throws Exception {
        var res = mvc.perform(multipart("/api/v1/imports")
                        .file(new MockMultipartFile("file", "cas.pdf", "application/pdf", file))
                        .file(new MockMultipartFile("settings", "", MediaType.APPLICATION_JSON_VALUE, json.writeValueAsBytes(settings)))
                        .header("Authorization", "Bearer " + token))
                .andReturn().getResponse();
        assertThat(res.getStatus()).as(res.getContentAsString()).isEqualTo(expected);
        return json.readTree(res.getContentAsString(StandardCharsets.UTF_8));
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
