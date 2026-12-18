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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.*;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** The family emergency file: nominees, contacts, encrypted notes, readiness, privacy between families, export and delete. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {"app.security.registration-mode=OPEN", "app.security.auth-rate-limit-per-minute=1000"})
@Testcontainers(disabledWithoutDocker = true)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class EmergencyIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    static final String PW = "Emergency-Pass-1";
    static String admin, other, member;
    static long asha, ravi, account, fd, flat, loan, contact;

    @Test @Order(1)
    void startsWithWhatIsMissing() throws Exception {
        admin = signUp("admin@em.test", "Emergency family");
        asha = call(post("/api/v1/family-members"), admin, Map.of("fullName", "Asha", "relationship", "SELF"), 201).get("id").asLong();
        ravi = call(post("/api/v1/family-members"), admin, Map.of("fullName", "Ravi", "relationship", "SPOUSE"), 201).get("id").asLong();
        account = call(post("/api/v1/accounts"), admin, Map.of("name", "Asha demat", "accountType", "DEMAT", "institution", "QA Broker",
                "owners", List.of(Map.of("familyMemberId", asha, "role", "PRIMARY"))), 201).get("id").asLong();
        fd = nw(ravi, "FIXED_DEPOSIT", "Ravi FD");
        flat = nw(ravi, "REAL_ESTATE", "Flat");
        loan = nw(ravi, "HOME_LOAN", "Home loan");
        JsonNode v = call(get("/api/v1/emergency"), admin, null, 200);
        assertThat(v.get("readinessPct").asInt()).isZero();
        assertThat(v.get("checks").toString()).contains("Asha demat (Asha) has no nominee").contains("Ravi FD (Ravi) has no nominee")
                .contains("person to contact").contains("where the will is").doesNotContain("Flat");     // property takes no nomination
        assertThat(find(v.get("assets"), flat).get("status").asText()).isEqualTo("NOT_NEEDED");
        assertThat(v.get("assets").toString()).doesNotContain("Home loan");                              // liabilities are not listed
    }

    @Test @Order(2)
    void nomineeSharesMustAddUp() throws Exception {
        String url = "/api/v1/emergency/nominees";
        call(put(url), admin, nominees("ACCOUNT", account, List.of(n("Ravi", "Spouse", "60"), n("Riya", "Daughter", "30"))), 422);
        call(put(url), admin, nominees("ACCOUNT", account, List.of(n("Ravi", "Spouse", "50"), n(" ravi ", null, "50"))), 422);
        List<Map<String, Object>> eleven = new ArrayList<>();
        for (int i = 0; i < 11; i++) eleven.add(n("N" + i, null, i < 10 ? "9" : "10"));
        call(put(url), admin, nominees("ACCOUNT", account, eleven), 400);
        call(put(url), admin, nominees("ACCOUNT", account, List.of(n("", null, "100"))), 400);
        call(put(url), admin, nominees("ACCOUNT", 99999999, List.of(n("Ravi", null, "100"))), 404);
        call(put(url), admin, nominees("NET_WORTH", loan, List.of(n("Ravi", null, "100"))), 404);          // not an asset
        call(put(url), admin, nominees("ACCOUNT", account, List.of(n("Ravi", "Spouse", "66.67"), n("Riya", "Daughter", "33.33"))), 204);
        call(put(url), admin, nominees("NET_WORTH", fd, List.of(n("Asha", "Spouse", "100"))), 204);
        JsonNode v = call(get("/api/v1/emergency"), admin, null, 200);
        assertThat(find(v.get("accounts"), account).get("status").asText()).isEqualTo("OK");
        assertThat(find(v.get("accounts"), account).get("nominees").size()).isEqualTo(2);
        // Replacing with an empty list removes them.
        call(put(url), admin, nominees("NET_WORTH", fd, List.of()), 204);
        assertThat(find(call(get("/api/v1/emergency"), admin, null, 200).get("assets"), fd).get("status").asText()).isEqualTo("MISSING");
        call(put(url), admin, nominees("NET_WORTH", fd, List.of(n("Asha", "Spouse", "100"))), 204);
    }

    @Test @Order(3)
    void contactsAndEncryptedNotes() throws Exception {
        call(post("/api/v1/emergency/contacts"), admin, Map.of("name", "QA Chartered Accountant", "role", "CA", "email", "not-an-email"), 400);
        contact = call(post("/api/v1/emergency/contacts"), admin, Map.of("name", "QA Chartered Accountant", "role", "CA", "phone", "+91 90000 00000",
                "email", "ca@example.test"), 201).get("id").asLong();
        call(put("/api/v1/emergency/contacts/" + contact), admin, Map.of("name", "QA CA Firm", "role", "CA"), 204);
        long temp = call(post("/api/v1/emergency/contacts"), admin, Map.of("name", "Temp", "role", "Friend"), 201).get("id").asLong();
        call(delete("/api/v1/emergency/contacts/" + temp), admin, null, 204);
        call(delete("/api/v1/emergency/contacts/" + temp), admin, null, 404);
        String secret = "Will is in the QA bank locker number 42";
        call(put("/api/v1/emergency/info"), admin, Map.of("willLocation", secret, "documentsLocation", "Blue file in the study", "instructions", "Call the CA first"), 204);
        byte[] sealed = jdbc.queryForObject("select sealed from emergency_info", byte[].class);
        assertThat(new String(sealed, StandardCharsets.ISO_8859_1)).doesNotContain("locker").doesNotContain("Blue file");
        JsonNode v = call(get("/api/v1/emergency"), admin, null, 200);
        assertThat(v.get("info").get("willLocation").asText()).isEqualTo(secret);
        assertThat(v.get("contacts").size()).isEqualTo(1);
        assertThat(v.get("contacts").get(0).get("name").asText()).isEqualTo("QA CA Firm");
        assertThat(v.get("readinessPct").asInt()).isEqualTo(100);
        assertThat(v.get("checks").size()).isZero();
        call(put("/api/v1/emergency/info"), admin, Map.of("willLocation", "x".repeat(2001)), 400);
    }

    @Test @Order(3)
    void savesAtTheSameMomentNeverDoubleTheList() throws Exception {
        var pool = java.util.concurrent.Executors.newFixedThreadPool(8);
        List<java.util.concurrent.Future<Integer>> results = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            List<Map<String, Object>> list = i % 2 == 0 ? List.of(n("A", null, "60"), n("B", null, "40")) : List.of(n("C", null, "50"), n("D", null, "50"));
            results.add(pool.submit(() -> mvc.perform(put("/api/v1/emergency/nominees").header("Authorization", "Bearer " + admin)
                    .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(nominees("ACCOUNT", account, list)))).andReturn().getResponse().getStatus()));
        }
        for (var f : results) assertThat(f.get()).isEqualTo(204);
        pool.shutdown();
        assertThat(jdbc.queryForObject("select sum(share_pct) from nominations where subject_kind = 'ACCOUNT' and subject_id = ?", java.math.BigDecimal.class, account))
                .isEqualByComparingTo("100");
        call(put("/api/v1/emergency/nominees"), admin, nominees("ACCOUNT", account, List.of(n("Ravi", "Spouse", "66.67"), n("Riya", "Daughter", "33.33"))), 204);
    }

    @Test @Order(4)
    void onlyThisFamilysAdminsCanSeeOrChangeIt() throws Exception {
        long u = call(post("/api/v1/admin/users"), admin, Map.of("email", "m@em.test", "fullName", "Member", "temporaryPassword", PW, "roles", List.of("FAMILY_MEMBER")), 201).get("id").asLong();
        call(put("/api/v1/admin/users/" + u + "/permissions"), admin, Map.of("permissions", List.of(Map.of("familyMemberId", asha, "canView", true, "canEdit", true))), 200);
        member = login("m@em.test");
        call(get("/api/v1/emergency"), member, null, 403);
        call(put("/api/v1/emergency/info"), member, Map.of("willLocation", "x"), 403);
        call(post("/api/v1/emergency/contacts"), member, Map.of("name", "x", "role", "y"), 403);
        call(get("/api/v1/emergency"), null, null, 401);

        other = signUp("other@em.test", "Other family");
        JsonNode v = call(get("/api/v1/emergency"), other, null, 200);
        assertThat(v.toString()).doesNotContain("Asha").doesNotContain("QA CA Firm").doesNotContain("locker");
        assertThat(v.path("info").isMissingNode() || v.path("info").isNull()).isTrue();
        call(put("/api/v1/emergency/nominees"), other, nominees("ACCOUNT", account, List.of(n("Thief", null, "100"))), 404);
        call(put("/api/v1/emergency/nominees"), other, nominees("NET_WORTH", fd, List.of(n("Thief", null, "100"))), 404);
        call(put("/api/v1/emergency/contacts/" + contact), other, Map.of("name", "x", "role", "y"), 404);
        call(delete("/api/v1/emergency/contacts/" + contact), other, null, 404);
        call(post("/api/v1/emergency/contacts"), other, Map.of("name", "Their CA", "role", "CA"), 201);
        call(put("/api/v1/emergency/info"), other, Map.of("instructions", "theirs"), 204);
    }

    @Test @Order(5)
    void theFamilyDownloadIncludesItAndDeletingAFamilyRemovesOnlyTheirs() throws Exception {
        var res = mvc.perform(get("/api/v1/household/export").header("Authorization", "Bearer " + admin)).andReturn().getResponse();
        assertThat(res.getStatus()).isEqualTo(200);
        Map<String, String> files = new HashMap<>();
        try (var zip = new ZipInputStream(new ByteArrayInputStream(res.getContentAsByteArray()))) {
            for (var e = zip.getNextEntry(); e != null; e = zip.getNextEntry()) files.put(e.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
        }
        assertThat(files.get("nominations.csv")).contains("Riya");
        assertThat(files.get("emergency_contacts.csv")).contains("QA CA Firm").doesNotContain("Their CA");
        assertThat(files.get("emergency_information.json")).contains("locker number 42");
        call(post("/api/v1/household/delete"), other, Map.of("confirmName", "Other family", "password", PW), 204);
        assertThat(jdbc.queryForObject("select count(*) from emergency_contacts where name = 'Their CA'", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from emergency_info", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from nominations", Integer.class)).isEqualTo(3);
    }

    // ---------------------------------------------------------------- helpers

    private long nw(long memberId, String category, String name) throws Exception {
        return call(post("/api/v1/net-worth/items"), admin, Map.of("familyMemberId", memberId, "category", category, "name", name,
                "currentValue", "100000", "valueAsOf", LocalDate.now().toString()), 201).get("id").asLong();
    }

    private static Map<String, Object> n(String name, String rel, String share) {
        Map<String, Object> m = new HashMap<>(Map.of("name", name, "sharePct", share));
        if (rel != null) m.put("relationship", rel);
        return m;
    }

    private static Map<String, Object> nominees(String kind, long id, List<Map<String, Object>> list) {
        return Map.of("subjectKind", kind, "subjectId", id, "nominees", list);
    }

    private static JsonNode find(JsonNode list, long id) {
        for (JsonNode x : list) if (x.get("id").asLong() == id) return x;
        throw new AssertionError("no " + id + " in " + list);
    }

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
