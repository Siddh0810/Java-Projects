package com.familywealth.integration;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * An installation at V17 (Insights) with data upgrades through two-step sign-in (V18), the emergency file (V19) and the tour
 * (V20): nothing is lost, nobody is locked out, and people who already used the app are not shown the first-time tour.
 */
@Testcontainers(disabledWithoutDocker = true)
class UpgradeToV20IntegrationTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Test
    void existingFamiliesUpgradeWithNothingLostAndNoOneLockedOut() {
        var ds = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        Flyway.configure().dataSource(ds).locations("classpath:db/migration").target("17").load().migrate();
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        // Synthetic data as V17 stored it: a family, its admin, a member, an account and a goal.
        jdbc.update("insert into households (name) values ('QA Upgrade family')");
        Long h = jdbc.queryForObject("select id from households", Long.class);
        jdbc.update("insert into users (email, password_hash, full_name, household_id) values ('old-admin@example.test', 'x', 'Old admin', ?), ('old-kid@example.test', 'x', 'Kid', ?)", h, h);
        jdbc.update("insert into user_roles (user_id, role_code) select id, 'ADMIN' from users where email = 'old-admin@example.test'");
        jdbc.update("insert into family_members (full_name, relationship, household_id) values ('Asha', 'SELF', ?)", h);
        jdbc.update("insert into goals (household_id, name, target_amount, target_date) values (?, 'House', 5000000, date '2032-01-01')", h);
        jdbc.update("insert into refresh_tokens (user_id, token_hash, family_id, expires_at) select id, 'h' || id, gen_random_uuid(), now() + interval '1 day' from users");
        int before = jdbc.queryForObject("select count(*) from refresh_tokens where revoked_at is null", Integer.class);

        var result = Flyway.configure().dataSource(ds).locations("classpath:db/migration").load().migrate();

        assertThat(result.success).isTrue();
        assertThat(jdbc.queryForObject("select max(version::int) from flyway_schema_history where success", Integer.class)).isGreaterThanOrEqualTo(20);
        // Nobody needs a code they never set up, and no family suddenly requires it.
        assertThat(jdbc.queryForObject("select count(*) from users where totp_secret is not null or totp_enabled_at is not null", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from households where require_two_factor", Integer.class)).isZero();
        // People who already used the app are not interrupted by the first-time tour; their sessions carry on.
        assertThat(jdbc.queryForObject("select count(*) from users where tour_completed_at is null", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from refresh_tokens where revoked_at is null", Integer.class)).isEqualTo(before);
        // Existing data untouched; the new tables are empty and ready.
        assertThat(jdbc.queryForObject("select count(*) from goals where name = 'House'", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from family_members", Integer.class)).isEqualTo(1);
        for (String t : new String[]{"user_recovery_codes", "login_challenges", "nominations", "emergency_contacts", "emergency_info"}) {
            assertThat(jdbc.queryForObject("select count(*) from " + t, Integer.class)).as(t).isZero();
        }
        // A user added after the upgrade gets the tour.
        jdbc.update("insert into users (email, password_hash, full_name, household_id) values ('new@example.test', 'x', 'New', ?)", h);
        assertThat(jdbc.queryForObject("select tour_completed_at is null from users where email = 'new@example.test'", Boolean.class)).isTrue();
    }
}
