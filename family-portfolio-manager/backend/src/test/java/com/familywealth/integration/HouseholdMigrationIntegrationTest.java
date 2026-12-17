package com.familywealth.integration;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;

/** An existing single-family installation upgrades into one household, with nothing lost or reassigned. */
@Testcontainers(disabledWithoutDocker = true)
class HouseholdMigrationIntegrationTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Test
    void existingFamilyBecomesOneHouseholdAndItsFirstAdminRunsThePlatform() {
        var ds = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        Flyway.configure().dataSource(ds).locations("classpath:db/migration").target("12").load().migrate();
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        // Synthetic data as the single-family version stored it.
        jdbc.update("insert into users (email, password_hash, full_name) values ('admin@example.test', 'x', 'Admin'), ('second@example.test', 'x', 'Second admin'), ('kid@example.test', 'x', 'Kid')");
        jdbc.update("insert into user_roles (user_id, role_code) select id, 'ADMIN' from users where email in ('admin@example.test', 'second@example.test')");
        jdbc.update("insert into user_roles (user_id, role_code) select id, 'READ_ONLY' from users where email = 'kid@example.test'");
        jdbc.update("insert into family_members (full_name, relationship) values ('Asha', 'SELF'), ('Ravi', 'SPOUSE')");
        jdbc.update("insert into family_groups (name) values ('Parents')");
        jdbc.update("insert into import_mappings (source_code, mapping_type, source_value, target_id) values ('CSV_TEMPLATE', 'MEMBER', 'ASHA', 1)");
        jdbc.update("insert into audit_logs (entity_type, entity_id, action) values ('USER', '1', 'REGISTER')");

        Flyway.configure().dataSource(ds).locations("classpath:db/migration").load().migrate();

        assertThat(jdbc.queryForList("select name from households", String.class)).containsExactly("My Family");
        Long h = jdbc.queryForObject("select id from households", Long.class);
        for (String table : new String[]{"users", "family_members", "family_groups", "import_mappings", "audit_logs"}) {
            assertThat(jdbc.queryForObject("select count(*) from " + table + " where household_id is distinct from ?", Integer.class, h)).as(table).isZero();
        }
        assertThat(jdbc.queryForObject("select count(*) from family_members", Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForList("select u.email from users u join user_roles r on r.user_id = u.id where r.role_code = 'PLATFORM_ADMIN'", String.class))
                .containsExactly("admin@example.test");
        assertThat(jdbc.queryForList("select role_code from user_roles r join users u on u.id = r.user_id where u.email = 'admin@example.test' order by 1", String.class))
                .containsExactly("ADMIN", "PLATFORM_ADMIN");
    }

    @Test
    void emptyInstallationGetsNoHousehold() {
        var ds = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        jdbc.execute("create schema if not exists fresh");
        Flyway.configure().dataSource(ds).schemas("fresh").locations("classpath:db/migration").load().migrate();
        assertThat(jdbc.queryForObject("select count(*) from fresh.households", Integer.class)).isZero();
    }
}
