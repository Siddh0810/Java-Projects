package com.familywealth.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Documents against PostgreSQL: encrypted storage, content checks, permissions, search, download and deletion. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class DocumentIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Value("${app.storage.root}") String storageRoot;
    static String admin, user;
    static long asha, ravi, accountA, accountR, doc, raviDoc;
    static final byte[] PDF = "%PDF-1.7\n% Contract note for synthetic trade\n%%EOF".getBytes(StandardCharsets.US_ASCII);

    @Test @Order(1)
    void setUp() throws Exception {
        call(post("/api/v1/auth/register"), null, Map.of("email", "admin@example.test", "password", "Admin-Pass-123", "fullName", "Admin", "acceptTerms", true), 201);
        admin = login("admin@example.test", "Admin-Pass-123");
        asha = call(post("/api/v1/family-members"), admin, Map.of("fullName", "Asha", "relationship", "SELF"), 201).get("id").asLong();
        ravi = call(post("/api/v1/family-members"), admin, Map.of("fullName", "Ravi", "relationship", "SPOUSE"), 201).get("id").asLong();
        long u = call(post("/api/v1/admin/users"), admin, Map.of("email", "asha@example.test", "fullName", "Asha", "temporaryPassword", "Asha-Pass-1234",
                "roles", new String[]{"FAMILY_MEMBER"}), 201).get("id").asLong();
        call(put("/api/v1/admin/users/" + u + "/permissions"), admin, Map.of("permissions", List.of(Map.of("familyMemberId", asha, "canView", true, "canEdit", true))), 200);
        user = login("asha@example.test", "Asha-Pass-1234");
        accountA = account(asha);
        accountR = account(ravi);
        assertThat(call(get("/api/v1/documents/status"), user, null, 200).get("available").asBoolean()).isTrue();
    }

    @Test @Order(2)
    void uploadIsCheckedAndStoredEncrypted() throws Exception {
        JsonNode d = upload(user, "../../Contract Note 11-Dec.pdf", PDF, meta(asha, accountA, "CONTRACT_NOTE", null), 201);
        doc = d.get("id").asLong();
        assertThat(d.get("originalFilename").asText()).isEqualTo("Contract Note 11-Dec.pdf");
        assertThat(d.get("title").asText()).isEqualTo("Contract Note 11-Dec");
        assertThat(d.get("fileType").asText()).isEqualTo("PDF");
        String key = jdbc.queryForObject("select storage_key from documents where id = ?", String.class, doc);
        byte[] onDisk = Files.readAllBytes(Paths.get(storageRoot).toAbsolutePath().normalize().resolve(key));
        assertThat(new String(onDisk, StandardCharsets.ISO_8859_1)).doesNotContain("%PDF").doesNotContain("Contract note");

        assertThat(upload(user, "copy.pdf", PDF, meta(asha, null, "OTHER", null), 409).toString()).contains("already stored");
        assertThat(upload(user, "fake.pdf", "PK\u0003\u0004not really".getBytes(StandardCharsets.ISO_8859_1), meta(asha, null, "OTHER", null), 422)
                .toString()).contains("not a PDF");
        upload(user, "script.html", "<script>".getBytes(StandardCharsets.UTF_8), meta(asha, null, "OTHER", null), 422);
        upload(user, "ravi.pdf", "%PDF-1.4 ravi".getBytes(StandardCharsets.US_ASCII), meta(ravi, null, "OTHER", null), 403);   // no edit right on Ravi
        upload(user, "wrong-account.pdf", "%PDF-1.4 x".getBytes(StandardCharsets.US_ASCII), meta(asha, accountR, "OTHER", null), 422);
    }

    @Test @Order(3)
    void downloadReturnsTheOriginalSafely() throws Exception {
        var res = mvc.perform(get("/api/v1/documents/" + doc + "/download").header("Authorization", "Bearer " + user)).andReturn().getResponse();
        assertThat(res.getStatus()).isEqualTo(200);
        assertThat(res.getContentAsByteArray()).isEqualTo(PDF);
        assertThat(res.getContentType()).isEqualTo("application/pdf");
        assertThat(res.getHeader("Content-Disposition"))
                .isEqualTo("attachment; filename=\"Contract Note 11-Dec.pdf\"; filename*=UTF-8''Contract%20Note%2011-Dec.pdf");
        assertThat(res.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(jdbc.queryForObject("select count(*) from audit_logs where entity_type = 'DOCUMENT' and action = 'DOWNLOAD'", Integer.class)).isEqualTo(1);
    }

    @Test @Order(4)
    void searchAndVisibility() throws Exception {
        raviDoc = upload(admin, "ravi-cas.pdf", "%PDF-1.4 CAS for Ravi".getBytes(StandardCharsets.US_ASCII), meta(ravi, null, "CAS", "Ravi CAS Nov"), 201).get("id").asLong();
        upload(user, "dividends.csv", "Date,Scheme,Amount\n2026-11-02,Sample Fund,120\n".getBytes(StandardCharsets.UTF_8), meta(asha, null, "DIVIDEND", "Dividends FY26"), 201);
        assertThat(call(get("/api/v1/documents"), user, null, 200).get("totalElements").asInt()).isEqualTo(2);         // not Ravi's
        assertThat(call(get("/api/v1/documents"), admin, null, 200).get("totalElements").asInt()).isEqualTo(3);
        assertThat(call(get("/api/v1/documents?q=contract"), user, null, 200).get("content").get(0).get("id").asLong()).isEqualTo(doc);
        assertThat(call(get("/api/v1/documents?q=fy26"), user, null, 200).get("totalElements").asInt()).isEqualTo(1);
        assertThat(call(get("/api/v1/documents?q=100%25"), user, null, 200).get("totalElements").asInt()).isZero();  // % is literal
        assertThat(call(get("/api/v1/documents?category=DIVIDEND"), user, null, 200).get("totalElements").asInt()).isEqualTo(1);
        assertThat(call(get("/api/v1/documents?accountId=" + accountA), user, null, 200).get("totalElements").asInt()).isEqualTo(1);
        call(get("/api/v1/documents/" + raviDoc), user, null, 404);
        call(get("/api/v1/documents/" + raviDoc + "/download"), user, null, 404);
        call(get("/api/v1/documents?memberId=" + ravi), user, null, 403);
    }

    @Test @Order(5)
    void editAndDeleteNeedRightsAndAReason() throws Exception {
        Map<String, Object> m = meta(asha, accountA, "CONTRACT_NOTE", "Contract note 11 Dec 2026");
        m.put("documentDate", "2026-12-11");
        assertThat(call(put("/api/v1/documents/" + doc), user, m, 200).get("title").asText()).isEqualTo("Contract note 11 Dec 2026");
        call(delete("/api/v1/documents/" + raviDoc), user, Map.of("reason", "not mine"), 404);
        call(delete("/api/v1/documents/" + doc), user, Map.of("reason", " "), 400);
        call(delete("/api/v1/documents/" + doc), user, Map.of("reason", "Uploaded the wrong file"), 204);
        call(get("/api/v1/documents/" + doc), user, null, 404);
        assertThat(jdbc.queryForObject("select delete_reason from documents where id = ?", String.class, doc)).isEqualTo("Uploaded the wrong file");
        upload(user, "again.pdf", PDF, meta(asha, null, "OTHER", null), 201);                              // deleted: no longer a duplicate
    }

    private Map<String, Object> meta(long member, Long account, String category, String title) {
        Map<String, Object> m = new HashMap<>(Map.of("familyMemberId", member, "category", category));
        if (account != null) m.put("accountId", account);
        if (title != null) m.put("title", title);
        return m;
    }

    private JsonNode upload(String tok, String name, byte[] content, Map<String, Object> meta, int expected) throws Exception {
        var b = multipart("/api/v1/documents")
                .file(new MockMultipartFile("file", name, "application/octet-stream", content))
                .file(new MockMultipartFile("meta", "", MediaType.APPLICATION_JSON_VALUE, json.writeValueAsBytes(meta)))
                .header("Authorization", "Bearer " + tok);
        var res = mvc.perform(b).andReturn().getResponse();
        assertThat(res.getStatus()).as(res.getContentAsString()).isEqualTo(expected);
        return json.readTree(res.getContentAsString(StandardCharsets.UTF_8));
    }

    private long account(long member) throws Exception {
        return call(post("/api/v1/accounts"), admin, Map.of("name", "Acct " + member, "accountType", "DEMAT",
                "owners", new Object[]{Map.of("familyMemberId", member, "role", "PRIMARY")}), 201).get("id").asLong();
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
