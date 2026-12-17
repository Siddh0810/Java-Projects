package com.familywealth.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/**
 * Security tests (spec sections 25 and 26): authentication, tokens, roles, family-member authorization,
 * lockout, rate limits that cannot be dodged by faking an IP, headers, CORS and injection attempts.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "app.security.registration-mode=FIRST_USER_ONLY",
        "app.security.auth-rate-limit-per-minute=12",
        "app.security.api-rate-limit-per-minute=250",
        "app.cors.allowed-origins=https://family.example"})
@Testcontainers(disabledWithoutDocker = true)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class SecurityIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Value("${app.security.jwt-secret}") String jwtSecret;
    static String admin, reader, outsider;
    static long member;

    @Test @Order(1)
    void onlyTheFirstUserMayRegister() throws Exception {
        call(post("/api/v1/auth/register"), null, Map.of("email", "admin@example.test", "password", "Admin-Pass-123", "fullName", "Admin", "acceptTerms", true), 201);
        assertThat(call(post("/api/v1/auth/register"), null, Map.of("email", "intruder@example.test", "password", "Intruder-Pass-1", "fullName", "X", "acceptTerms", true), 403)
                .get("code").asText()).isEqualTo("REGISTRATION_CLOSED");
        admin = login("admin@example.test", "Admin-Pass-123");
        member = call(post("/api/v1/family-members"), admin, Map.of("fullName", "Asha", "relationship", "SELF"), 201).get("id").asLong();
        long r = call(post("/api/v1/admin/users"), admin, Map.of("email", "reader@example.test", "fullName", "Reader", "temporaryPassword", "Reader-Pass-123",
                "roles", new String[]{"READ_ONLY"}), 201).get("id").asLong();
        call(put("/api/v1/admin/users/" + r + "/permissions"), admin, Map.of("permissions", List.of(Map.of("familyMemberId", member, "canView", true, "canEdit", true))), 422);
        call(put("/api/v1/admin/users/" + r + "/permissions"), admin, Map.of("permissions", List.of(Map.of("familyMemberId", member, "canView", true, "canEdit", false))), 200);
        call(post("/api/v1/admin/users"), admin, Map.of("email", "outsider@example.test", "fullName", "Outsider", "temporaryPassword", "Outsider-Pass-1",
                "roles", new String[]{"FAMILY_MEMBER"}), 201);
        reader = login("reader@example.test", "Reader-Pass-123");
        outsider = login("outsider@example.test", "Outsider-Pass-1");
        call(post("/api/v1/admin/users"), admin, Map.of("email", "weak@example.test", "fullName", "Weak", "temporaryPassword", "password",
                "roles", new String[]{"FAMILY_MEMBER"}), 400);                                       // password policy
    }

    @Test @Order(2)
    void passwordsAreHashedWithBcrypt() {
        List<String> hashes = jdbc.queryForList("select password_hash from users", String.class);
        assertThat(hashes).isNotEmpty().allSatisfy(h -> assertThat(h).matches("^\\$2[aby]\\$12\\$.{53}$"));
        assertThat(jdbc.queryForObject("select count(*) from users where password_hash like '%Pass%'", Integer.class)).isZero();
    }

    @Test @Order(3)
    void requestsWithoutAValidTokenAreRejected() throws Exception {
        for (String url : List.of("/api/v1/family-members", "/api/v1/transactions", "/api/v1/documents", "/api/v1/portfolio/summary", "/api/v1/admin/users")) {
            assertThat(status(get(url), null)).as(url).isEqualTo(401);
        }
        String forged = admin.substring(0, admin.length() - 4) + (admin.endsWith("AAAA") ? "BBBB" : "AAAA");
        assertThat(status(get("/api/v1/family-members"), forged)).isEqualTo(401);
        var key = Keys.hmacShaKeyFor(Decoders.BASE64.decode(jwtSecret));
        String expired = Jwts.builder().issuer("family-wealth").subject("1").issuedAt(Date.from(Instant.now().minusSeconds(7200)))
                .expiration(Date.from(Instant.now().minusSeconds(3600))).claim("roles", List.of("ADMIN")).signWith(key).compact();
        assertThat(status(get("/api/v1/family-members"), expired)).isEqualTo(401);
        var otherKey = Keys.hmacShaKeyFor(new byte[32]);
        String wrongKey = Jwts.builder().issuer("family-wealth").subject("1").issuedAt(new Date())
                .expiration(Date.from(Instant.now().plusSeconds(600))).signWith(otherKey).compact();
        assertThat(status(get("/api/v1/family-members"), wrongKey)).isEqualTo(401);
        String unsigned = Jwts.builder().issuer("family-wealth").subject("1").issuedAt(new Date()).expiration(Date.from(Instant.now().plusSeconds(600))).compact();
        assertThat(status(get("/api/v1/family-members"), unsigned)).isEqualTo(401);
    }

    @Test @Order(4)
    void rolesAndFamilyMemberAccessAreEnforced() throws Exception {
        assertThat(status(get("/api/v1/admin/users"), reader)).isEqualTo(403);
        assertThat(status(get("/api/v1/admin/users"), outsider)).isEqualTo(403);
        assertThat(status(post("/api/v1/market-data/refresh"), outsider)).isEqualTo(403);
        assertThat(call(get("/api/v1/family-members"), outsider, null, 200).size()).isZero();             // sees nobody
        assertThat(status(get("/api/v1/transactions?memberIds=" + member), outsider)).isEqualTo(403);
        assertThat(status(get("/api/v1/portfolio/summary?memberIds=" + member), outsider)).isEqualTo(403);
        // read-only: may look, may not change anything
        assertThat(status(get("/api/v1/transactions?memberIds=" + member), reader)).isEqualTo(200);
        assertThat(status(post("/api/v1/family-members"), reader, Map.of("fullName", "X", "relationship", "SON"))).isEqualTo(403);
        assertThat(status(post("/api/v1/accounts"), reader, Map.of("name", "X", "accountType", "DEMAT",
                "owners", List.of(Map.of("familyMemberId", member, "role", "PRIMARY"))))).isEqualTo(403);
    }

    @Test @Order(5)
    void repeatedWrongPasswordsLockTheAccount() throws Exception {
        for (int i = 0; i < 5; i++) {
            JsonNode r = call(post("/api/v1/auth/login"), null, Map.of("email", "reader@example.test", "password", "wrong-" + i), 401);
            assertThat(r.toString()).doesNotContain("reader@example.test");
        }
        assertThat(call(post("/api/v1/auth/login"), null, Map.of("email", "reader@example.test", "password", "Reader-Pass-123"), 423)
                .get("code").asText()).isEqualTo("ACCOUNT_LOCKED");
        // an unknown email gets the same answer as a wrong password (no account discovery)
        String unknown = call(post("/api/v1/auth/login"), null, Map.of("email", "nobody@example.test", "password", "x"), 401).get("message").asText();
        String wrong = call(post("/api/v1/auth/login"), null, Map.of("email", "outsider@example.test", "password", "x"), 401).get("message").asText();
        assertThat(unknown).isEqualTo(wrong);
        assertThat(jdbc.queryForObject("select count(*) from login_history where success = false", Integer.class)).isGreaterThanOrEqualTo(7);
    }

    @Test @Order(6)
    void refreshTokensRotateAndReuseRevokesTheSession() throws Exception {
        MockHttpServletResponse res = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("email", "admin@example.test", "password", "Admin-Pass-123")))).andReturn().getResponse();
        String setCookie = res.getHeader("Set-Cookie");
        assertThat(setCookie).contains("HttpOnly").contains("SameSite=Strict").contains("Path=/api/v1/auth");
        Cookie first = res.getCookie("fw_refresh");
        MockHttpServletResponse r1 = mvc.perform(post("/api/v1/auth/refresh").cookie(first)).andReturn().getResponse();
        assertThat(r1.getStatus()).isEqualTo(200);
        Cookie second = r1.getCookie("fw_refresh");
        assertThat(second.getValue()).isNotEqualTo(first.getValue());
        assertThat(mvc.perform(post("/api/v1/auth/refresh").cookie(first)).andReturn().getResponse().getStatus()).isEqualTo(401);   // reuse
        assertThat(mvc.perform(post("/api/v1/auth/refresh").cookie(second)).andReturn().getResponse().getStatus()).isEqualTo(401);  // family revoked
        assertThat(jdbc.queryForObject("select count(*) from refresh_tokens where token_hash = ?", Integer.class, first.getValue())).isZero();   // stored hashed
    }

    @Test @Order(7)
    void securityHeadersAndCors() throws Exception {
        MockHttpServletResponse res = mvc.perform(get("/api/v1/family-members").header("Authorization", "Bearer " + admin)).andReturn().getResponse();
        assertThat(res.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(res.getHeader("X-Frame-Options")).isEqualTo("DENY");
        assertThat(res.getHeader("Content-Security-Policy")).contains("default-src 'none'");
        assertThat(res.getHeader("Cache-Control")).contains("no-store");
        var evil = mvc.perform(options("/api/v1/family-members").header("Origin", "https://evil.example")
                .header("Access-Control-Request-Method", "GET")).andReturn().getResponse();
        assertThat(evil.getStatus()).isEqualTo(403);
        assertThat(evil.getHeader("Access-Control-Allow-Origin")).isNull();
        var ok = mvc.perform(options("/api/v1/family-members").header("Origin", "https://family.example")
                .header("Access-Control-Request-Method", "GET")).andReturn().getResponse();
        assertThat(ok.getHeader("Access-Control-Allow-Origin")).isEqualTo("https://family.example");
    }

    @Test @Order(8)
    void injectionAttemptsAreHarmless() throws Exception {
        call(post("/api/v1/instruments"), admin, Map.of("assetType", "STOCK", "name", "Alpha", "symbol", "ALPHA", "exchange", "NSE"), 201);
        for (String q : List.of("' OR '1'='1", "%' OR 1=1 --", "'; DROP TABLE users; --", "\\")) {
            String enc = URLEncoder.encode(q, StandardCharsets.UTF_8);
            assertThat(call(get("/api/v1/instruments?q=" + enc), admin, null, 200).get("content").size()).as(q).isZero();
            assertThat(call(get("/api/v1/documents?q=" + enc), admin, null, 200).get("totalElements").asInt()).as(q).isZero();
        }
        assertThat(jdbc.queryForObject("select count(*) from users", Integer.class)).isEqualTo(3);
        // stored text comes back as data, never interpreted
        long m = call(post("/api/v1/family-members"), admin, Map.of("fullName", "<script>alert(1)</script>", "relationship", "SON"), 201).get("id").asLong();
        MockHttpServletResponse r = mvc.perform(get("/api/v1/family-members").header("Authorization", "Bearer " + admin)).andReturn().getResponse();
        assertThat(r.getContentType()).startsWith("application/json");
        assertThat(m).isPositive();
        // malformed input is a 400, never a server error
        assertThat(status(post("/api/v1/transactions"), admin, Map.of("familyMemberId", "abc"))).isEqualTo(400);
        var broken = mvc.perform(post("/api/v1/family-members").header("Authorization", "Bearer " + admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"fullName\": ")).andReturn().getResponse();
        assertThat(broken.getStatus()).isEqualTo(400);
        assertThat(broken.getContentAsString()).doesNotContain("Exception").doesNotContain("at com.");
    }

    @Test @Order(9)
    void loginRateLimitCannotBeDodgedWithAFakeForwardedIp() throws Exception {
        int limited = 0;
        for (int i = 0; i < 14; i++) {
            var r = mvc.perform(post("/api/v1/auth/forgot-password").header("X-Forwarded-For", "203.0.113." + i)
                    .contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"someone@example.test\"}")).andReturn().getResponse();
            if (r.getStatus() == 429) limited++;
        }
        assertThat(limited).isEqualTo(2);                                                              // limit 12 per minute, whatever the header says
    }

    @Test @Order(10)
    void readinessIsForAdministratorsAndNamesWhatIsMissing() throws Exception {
        assertThat(status(get("/api/v1/admin/readiness"), outsider)).isEqualTo(403);
        JsonNode r = call(get("/api/v1/admin/readiness"), admin, null, 200);
        assertThat(r.get("overall").asText()).isIn("WARN", "FAIL");                                // plain HTTP in tests
        int latest;
        try (var files = java.nio.file.Files.list(java.nio.file.Paths.get("src/main/resources/db/migration"))) {
            latest = files.map(f -> f.getFileName().toString()).filter(n -> n.matches("V[0-9]+__.*[.]sql"))
                    .mapToInt(n -> Integer.parseInt(n.substring(1, n.indexOf("__")))).max().orElseThrow();
        }
        assertThat(r.toString()).contains("REFRESH_COOKIE_SECURE").contains("SMTP_HOST").contains("schema at version " + latest + ".");
    }

    @Test @Order(99)
    void theWholeApiIsRateLimited() throws Exception {
        int last = 0;
        for (int i = 0; i < 520 && last != 429; i++)   // twice the limit: exceeds it even if a minute window rolls over mid-loop
            last = status(get("/api/v1/auth/registration-status"), null);
        assertThat(last).isEqualTo(429);
    }

    private String login(String email, String password) throws Exception {
        return call(post("/api/v1/auth/login"), null, Map.of("email", email, "password", password), 200).get("accessToken").asText();
    }

    private int status(MockHttpServletRequestBuilder b, String tok) throws Exception {
        return status(b, tok, null);
    }

    private int status(MockHttpServletRequestBuilder b, String tok, Object body) throws Exception {
        if (tok != null) b = b.header("Authorization", "Bearer " + tok);
        if (body != null) b = b.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        return mvc.perform(b).andReturn().getResponse().getStatus();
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
