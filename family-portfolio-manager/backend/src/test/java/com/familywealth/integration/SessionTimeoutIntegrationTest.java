package com.familywealth.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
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
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Automatic sign-out: after 30 minutes without activity, and after 7 days in total, the server refuses to renew the
 * session even with a valid cookie. Time is moved by editing the token's timestamps instead of waiting.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {"app.security.session-idle-timeout=PT30M", "app.security.session-max-age=P7D",
        "app.security.auth-rate-limit-per-minute=1000"})
@Testcontainers(disabledWithoutDocker = true)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class SessionTimeoutIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    @Test @Order(1)
    void signInTellsTheAppItsLimitsAndTheCookieEndsWithTheSession() throws Exception {
        mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(
                Map.of("email", "owner@example.test", "password", "Owner-Pass-123", "fullName", "Owner", "acceptTerms", true)))).andReturn();
        MockHttpServletResponse res = login();
        JsonNode body = json.readTree(res.getContentAsString(StandardCharsets.UTF_8));
        assertThat(body.get("sessionIdleSeconds").asLong()).isEqualTo(1800);
        Instant ends = Instant.parse(body.get("sessionExpiresAt").asText());
        assertThat(Duration.between(Instant.now(), ends)).isBetween(Duration.ofDays(7).minusMinutes(1), Duration.ofDays(7));
        assertThat(res.getCookie("fw_refresh").getMaxAge()).isLessThanOrEqualTo((int) Duration.ofDays(7).toSeconds());
    }

    @Test @Order(2)
    void anActiveSessionRenewsAndKeepsItsStartTime() throws Exception {
        Cookie c = login().getCookie("fw_refresh");
        jdbc.update("update refresh_tokens set created_at = now() - interval '20 minutes', session_started_at = now() - interval '3 days' where revoked_at is null");
        MockHttpServletResponse r = refresh(c);
        assertThat(r.getStatus()).isEqualTo(200);
        Instant ends = Instant.parse(json.readTree(r.getContentAsString()).get("sessionExpiresAt").asText());
        assertThat(Duration.between(Instant.now(), ends)).isBetween(Duration.ofDays(4).minusMinutes(1), Duration.ofDays(4));   // 7 days from sign-in, not from renewal
    }

    @Test @Order(3)
    void aSessionUnusedForLongerThanTheIdleLimitIsRefused() throws Exception {
        Cookie c = login().getCookie("fw_refresh");
        jdbc.update("update refresh_tokens set created_at = now() - interval '31 minutes' where revoked_at is null");
        MockHttpServletResponse r = refresh(c);
        assertThat(r.getStatus()).isEqualTo(401);
        assertThat(json.readTree(r.getContentAsString()).get("code").asText()).isEqualTo("SESSION_IDLE");
        assertThat(refresh(c).getStatus()).isEqualTo(401);                                  // and stays refused
    }

    @Test @Order(4)
    void aSessionOlderThanTheMaximumAgeIsRefusedHoweverActive() throws Exception {
        Cookie c = login().getCookie("fw_refresh");
        jdbc.update("update refresh_tokens set created_at = now() - interval '1 minute', session_started_at = now() - interval '7 days 1 minute' where revoked_at is null");
        MockHttpServletResponse r = refresh(c);
        assertThat(r.getStatus()).isEqualTo(401);
        assertThat(json.readTree(r.getContentAsString()).get("code").asText()).isEqualTo("SESSION_EXPIRED");
        // Signing in again starts a fresh session.
        assertThat(refresh(login().getCookie("fw_refresh")).getStatus()).isEqualTo(200);
    }

    private MockHttpServletResponse login() throws Exception {
        MockHttpServletResponse res = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("email", "owner@example.test", "password", "Owner-Pass-123")))).andReturn().getResponse();
        assertThat(res.getStatus()).isEqualTo(200);
        return res;
    }

    private MockHttpServletResponse refresh(Cookie c) throws Exception {
        return mvc.perform(post("/api/v1/auth/refresh").cookie(c)).andReturn().getResponse();
    }
}
