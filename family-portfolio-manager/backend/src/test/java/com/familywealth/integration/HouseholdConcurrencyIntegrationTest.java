package com.familywealth.integration;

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
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.*;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Sign-ups that arrive at the same moment: one first account, and one family per invite link. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {"app.security.registration-mode=INVITE_ONLY", "app.security.auth-rate-limit-per-minute=1000"})
@Testcontainers(disabledWithoutDocker = true)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class HouseholdConcurrencyIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    static final int N = 8;

    @Test @Order(1)
    void simultaneousFirstSignUpsCreateExactlyOnePlatformAdministrator() throws Exception {
        List<Integer> codes = race(i -> body("first" + i + "@example.test", null));
        assertThat(codes).containsOnlyOnce(201);
        assertThat(jdbc.queryForObject("select count(*) from user_roles where role_code = 'PLATFORM_ADMIN'", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from households", Integer.class)).isEqualTo(1);
    }

    @Test @Order(2)
    void anInviteLinkUsedAtTheSameMomentCreatesOneFamily() throws Exception {
        String owner = jdbc.queryForObject("select email from users", String.class);
        String token = json.readTree(mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("email", owner, "password", "Race-Pass-1234")))).andReturn().getResponse().getContentAsString()).get("accessToken").asText();
        String invite = json.readTree(mvc.perform(post("/api/v1/platform/invites").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andReturn().getResponse().getContentAsString()).get("token").asText();
        List<Integer> codes = race(i -> body("invited" + i + "@example.test", invite));
        assertThat(codes).containsOnlyOnce(201);
        assertThat(jdbc.queryForObject("select count(*) from households", Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from users where email like 'invited%'", Integer.class)).isEqualTo(1);
    }

    private Map<String, Object> body(String email, String invite) {
        Map<String, Object> b = new HashMap<>(Map.of("email", email, "password", "Race-Pass-1234", "fullName", "R", "acceptTerms", true));
        if (invite != null) b.put("inviteToken", invite);
        return b;
    }

    private List<Integer> race(java.util.function.IntFunction<Map<String, Object>> bodies) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(N);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();
        for (int i = 0; i < N; i++) {
            int n = i;
            futures.add(pool.submit(() -> {
                start.await();
                return mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(bodies.apply(n)))).andReturn().getResponse().getStatus();
            }));
        }
        start.countDown();
        List<Integer> codes = new ArrayList<>();
        for (var f : futures) codes.add(f.get(60, TimeUnit.SECONDS));
        pool.shutdown();
        return codes;
    }
}
