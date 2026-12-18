package com.familywealth.integration;

import com.familywealth.auth.twofactor.Totp;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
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

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Two-step sign-in end to end: setup, sign-in with codes and recovery codes, lockout, the family rule and admin reset. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {"app.security.registration-mode=OPEN", "app.security.auth-rate-limit-per-minute=1000"})
@Testcontainers(disabledWithoutDocker = true)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class TwoFactorIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    static final String PW = "Two-Step-Pass-123";
    static String admin;
    static long adminId;
    static byte[] secret;
    static List<String> recovery;

    @Test @Order(1)
    void settingUpNeedsThePasswordAndAWorkingCode() throws Exception {
        admin = signUp("admin@2fa.test", "Two step family");
        adminId = call(get("/api/v1/auth/me"), admin, null, 200).get("id").asLong();
        assertThat(call(get("/api/v1/auth/2fa"), admin, null, 200).get("enabled").asBoolean()).isFalse();
        assertThat(call(post("/api/v1/auth/2fa/setup"), admin, Map.of("password", "wrong-password"), 422).get("code").asText()).isEqualTo("WRONG_PASSWORD");
        JsonNode setup = call(post("/api/v1/auth/2fa/setup"), admin, Map.of("password", PW), 200);
        secret = Totp.fromBase32(setup.get("secret").asText());
        assertThat(setup.get("otpauthUri").asText()).startsWith("otpauth://totp/Family%20Wealth:admin%402fa.test");
        assertThat(call(post("/api/v1/auth/2fa/enable"), admin, Map.of("code", "000000"), 422).get("code").asText()).isEqualTo("TWO_FACTOR_CODE");
        JsonNode codes = call(post("/api/v1/auth/2fa/enable"), admin, Map.of("code", code(0)), 200).get("codes");
        recovery = new ArrayList<>();
        codes.forEach(c -> recovery.add(c.asText()));
        assertThat(recovery).hasSize(10).allMatch(c -> c.matches("[A-Z2-9]{4}-[A-Z2-9]{4}-[A-Z2-9]{4}"));
        JsonNode status = call(get("/api/v1/auth/2fa"), admin, null, 200);
        assertThat(status.get("enabled").asBoolean()).isTrue();
        assertThat(status.get("recoveryCodesLeft").asInt()).isEqualTo(10);
        // Nothing readable is stored: the secret is encrypted and recovery codes are hashes.
        byte[] stored = jdbc.queryForObject("select totp_secret from users where id = ?", byte[].class, adminId);
        assertThat(new String(stored, StandardCharsets.ISO_8859_1)).doesNotContain(Totp.base32(secret)).doesNotContain(new String(secret, StandardCharsets.ISO_8859_1));
        assertThat(jdbc.queryForList("select code_hash from user_recovery_codes where user_id = ?", String.class, adminId))
                .noneMatch(h -> recovery.stream().anyMatch(c -> h.contains(c.replace("-", ""))));
    }

    @Test @Order(2)
    void signingInNeedsAFreshCodeAfterThePassword() throws Exception {
        var res = raw(post("/api/v1/auth/login"), null, Map.of("email", "admin@2fa.test", "password", PW));
        JsonNode challenge = json.readTree(res.getContentAsString());
        assertThat(challenge.get("twoFactorRequired").asBoolean()).isTrue();
        assertThat(challenge.has("accessToken")).isFalse();
        assertThat(res.getHeader("Set-Cookie")).as("no session before the code").isNull();
        String c = challenge.get("challenge").asText();
        assertThat(call(post("/api/v1/auth/login/verify"), null, Map.of("challenge", c, "code", "123456"), 401).get("code").asText()).isEqualTo("TWO_FACTOR_CODE");
        // The code already used to switch two-step on cannot be used again.
        assertThat(call(post("/api/v1/auth/login/verify"), null, Map.of("challenge", c, "code", code(0)), 401).get("code").asText()).isEqualTo("TWO_FACTOR_CODE");
        var ok = raw(post("/api/v1/auth/login/verify"), null, Map.of("challenge", c, "code", code(1)));
        assertThat(ok.getStatus()).isEqualTo(200);
        assertThat(json.readTree(ok.getContentAsString()).get("accessToken").asText()).isNotBlank();
        assertThat(ok.getHeader("Set-Cookie")).contains("HttpOnly");
        // A ticket works once.
        assertThat(call(post("/api/v1/auth/login/verify"), null, Map.of("challenge", c, "code", code(1)), 401).get("code").asText()).isEqualTo("TWO_FACTOR_EXPIRED");
        assertThat(call(post("/api/v1/auth/login/verify"), null, Map.of("challenge", "made-up", "code", code(1)), 401).get("code").asText()).isEqualTo("TWO_FACTOR_EXPIRED");
    }

    @Test @Order(3)
    void aRecoveryCodeWorksOnceAndExpiredTicketsAreRefused() throws Exception {
        String c = challenge("admin@2fa.test");
        call(post("/api/v1/auth/login/verify"), null, Map.of("challenge", c, "code", recovery.getFirst().toLowerCase()), 200);
        String again = challenge("admin@2fa.test");
        call(post("/api/v1/auth/login/verify"), null, Map.of("challenge", again, "code", recovery.getFirst()), 401);
        assertThat(call(get("/api/v1/auth/2fa"), admin, null, 200).get("recoveryCodesLeft").asInt()).isEqualTo(9);
        String old = challenge("admin@2fa.test");
        jdbc.update("update login_challenges set expires_at = now() - interval '1 minute'");
        assertThat(call(post("/api/v1/auth/login/verify"), null, Map.of("challenge", old, "code", recovery.get(1)), 401).get("code").asText()).isEqualTo("TWO_FACTOR_EXPIRED");
    }

    @Test @Order(4)
    void wrongCodesLockTheAccountLikeWrongPasswords() throws Exception {
        jdbc.update("update users set locked_until = null, failed_logins = 0 where id = ?", adminId);     // earlier tests' wrong codes count too
        for (int i = 0; i < 5; i++) {
            String c = challenge("admin@2fa.test");
            call(post("/api/v1/auth/login/verify"), null, Map.of("challenge", c, "code", String.format("%06d", 111111 + i)), 401);
        }
        assertThat(call(post("/api/v1/auth/login"), null, Map.of("email", "admin@2fa.test", "password", PW), 423).get("code").asText()).isEqualTo("ACCOUNT_LOCKED");
        jdbc.update("update users set locked_until = null, failed_logins = 0 where id = ?", adminId);
        // Five wrong codes on one ticket use it up.
        String c = challenge("admin@2fa.test");
        for (int i = 0; i < 5; i++) call(post("/api/v1/auth/login/verify"), null, Map.of("challenge", c, "code", "99999" + i), i < 5 ? 401 : 401);
        jdbc.update("update users set locked_until = null, failed_logins = 0 where id = ?", adminId);
        assertThat(call(post("/api/v1/auth/login/verify"), null, Map.of("challenge", c, "code", recovery.get(2)), 401).get("code").asText()).isEqualTo("TWO_FACTOR_EXPIRED");
    }

    @Test @Order(5)
    void theFamilyCanRequireItAndTheServerEnforcesIt() throws Exception {
        long member = call(post("/api/v1/family-members"), admin, Map.of("fullName", "Ravi", "relationship", "SON"), 201).get("id").asLong();
        long ravi = call(post("/api/v1/admin/users"), admin, Map.of("email", "ravi@2fa.test", "fullName", "Ravi", "temporaryPassword", PW,
                "roles", List.of("FAMILY_MEMBER")), 201).get("id").asLong();
        call(put("/api/v1/admin/users/" + ravi + "/permissions"), admin, Map.of("permissions", List.of(Map.of("familyMemberId", member, "canView", true, "canEdit", true))), 200);
        // An administrator without two-step cannot require it (they would lock themselves out).
        String plain = signUp("plain@2fa.test", "Plain family");
        assertThat(call(put("/api/v1/household/security"), plain, Map.of("requireTwoFactor", true), 422).get("code").asText()).isEqualTo("TWO_FACTOR_ADMIN_FIRST");
        String r = login("ravi@2fa.test");
        assertThat(call(put("/api/v1/household/security"), r, Map.of("requireTwoFactor", true), 403)).isNotNull();       // not an admin
        assertThat(call(put("/api/v1/household/security"), admin, Map.of("requireTwoFactor", true), 200).get("requireTwoFactor").asBoolean()).isTrue();

        // Ravi has not set it up: signed in, but everything except setting it up is closed.
        JsonNode me = call(get("/api/v1/auth/me"), r, null, 200);
        assertThat(me.get("twoFactorRequired").asBoolean()).isTrue();
        assertThat(me.get("twoFactorEnabled").asBoolean()).isFalse();
        assertThat(call(get("/api/v1/family-members"), r, null, 403).get("code").asText()).isEqualTo("TWO_FACTOR_SETUP_REQUIRED");
        assertThat(call(get("/api/v1/portfolio/holdings"), r, null, 403).get("code").asText()).isEqualTo("TWO_FACTOR_SETUP_REQUIRED");
        byte[] raviSecret = Totp.fromBase32(call(post("/api/v1/auth/2fa/setup"), r, Map.of("password", PW), 200).get("secret").asText());
        call(post("/api/v1/auth/2fa/enable"), r, Map.of("code", Totp.code(raviSecret, Totp.step(Instant.now().getEpochSecond()))), 200);
        call(get("/api/v1/family-members"), r, null, 200);
        // ...and while the family requires it, it cannot be switched off.
        jdbc.update("update users set totp_last_step = null where id = ?", ravi);
        assertThat(call(post("/api/v1/auth/2fa/disable"), r, Map.of("password", PW, "code", Totp.code(raviSecret, Totp.step(Instant.now().getEpochSecond()))), 422)
                .get("code").asText()).isEqualTo("TWO_FACTOR_REQUIRED");

        // Lost phone: the admin resets it; Ravi's sessions end and he sets it up again.
        call(post("/api/v1/admin/users/" + ravi + "/two-factor/reset"), r, null, 403);
        call(post("/api/v1/admin/users/" + ravi + "/two-factor/reset"), plain, null, 404);           // another family's admin
        assertThat(call(post("/api/v1/admin/users/" + adminId + "/two-factor/reset"), admin, null, 422).get("code").asText()).isEqualTo("TWO_FACTOR_SELF_RESET");
        call(post("/api/v1/admin/users/" + ravi + "/two-factor/reset"), admin, null, 204);
        assertThat(jdbc.queryForObject("select count(*) from refresh_tokens where user_id = ? and revoked_at is null", Integer.class, ravi)).isZero();
        assertThat(jdbc.queryForObject("select totp_secret is null and totp_enabled_at is null from users where id = ?", Boolean.class, ravi)).isTrue();
        call(put("/api/v1/household/security"), admin, Map.of("requireTwoFactor", false), 200);
    }

    @Test @Order(6)
    void newRecoveryCodesReplaceTheOldOnesAndSwitchingOffNeedsACode() throws Exception {
        jdbc.update("update users set totp_last_step = null where id = ?", adminId);
        JsonNode fresh = call(post("/api/v1/auth/2fa/recovery-codes"), admin, Map.of("password", PW, "code", code(0)), 200).get("codes");
        String c = challenge("admin@2fa.test");
        call(post("/api/v1/auth/login/verify"), null, Map.of("challenge", c, "code", recovery.get(3)), 401);            // old code dead
        call(post("/api/v1/auth/login/verify"), null, Map.of("challenge", c, "code", fresh.get(0).asText()), 200);
        call(post("/api/v1/auth/2fa/disable"), admin, Map.of("password", PW, "code", "000000"), 422);
        call(post("/api/v1/auth/2fa/disable"), admin, Map.of("password", PW, "code", fresh.get(1).asText()), 204);
        var res = raw(post("/api/v1/auth/login"), null, Map.of("email", "admin@2fa.test", "password", PW));
        assertThat(json.readTree(res.getContentAsString()).get("accessToken").asText()).isNotBlank();      // straight in again
        assertThat(jdbc.queryForObject("select count(*) from user_recovery_codes where user_id = ?", Integer.class, adminId)).isZero();
    }

    @Test @Order(7)
    void theFirstTimeTourIsRememberedPerPerson() throws Exception {
        String fresh = signUp("new@2fa.test", "New family");
        assertThat(call(get("/api/v1/auth/me"), fresh, null, 200).get("tourCompleted").asBoolean()).isFalse();
        assertThat(call(put("/api/v1/auth/me/tour"), fresh, Map.of("completed", true), 200).get("tourCompleted").asBoolean()).isTrue();
        assertThat(call(get("/api/v1/auth/me"), fresh, null, 200).get("tourCompleted").asBoolean()).isTrue();
        assertThat(call(put("/api/v1/auth/me/tour"), fresh, Map.of("completed", false), 200).get("tourCompleted").asBoolean()).isFalse();
        call(put("/api/v1/auth/me/tour"), null, Map.of("completed", true), 401);
    }

    // ---------------------------------------------------------------- helpers

    /** A code {@code offset} steps from now (each step's code works once, so later checks use later steps). */
    private static String code(int offset) { return Totp.code(secret, Totp.step(Instant.now().getEpochSecond()) + offset); }

    private String challenge(String email) throws Exception {
        return call(post("/api/v1/auth/login"), null, Map.of("email", email, "password", PW), 200).get("challenge").asText();
    }

    private String signUp(String email, String family) throws Exception {
        call(post("/api/v1/auth/register"), null, Map.of("email", email, "password", PW, "fullName", "T", "householdName", family, "acceptTerms", true), 201);
        return login(email);
    }

    private String login(String email) throws Exception {
        return call(post("/api/v1/auth/login"), null, Map.of("email", email, "password", PW), 200).get("accessToken").asText();
    }

    private MockHttpServletResponse raw(MockHttpServletRequestBuilder b, String tok, Object body) throws Exception {
        if (tok != null) b = b.header("Authorization", "Bearer " + tok);
        if (body != null) b = b.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        return mvc.perform(b).andReturn().getResponse();
    }

    private JsonNode call(MockHttpServletRequestBuilder b, String tok, Object body, int expected) throws Exception {
        var res = raw(b, tok, body);
        assertThat(res.getStatus()).as(res.getContentAsString()).isEqualTo(expected);
        String c = res.getContentAsString(StandardCharsets.UTF_8);
        return c.isBlank() ? json.nullNode() : json.readTree(c);
    }
}
