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
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/**
 * Several families on one installation: two households whose members, accounts and names are identical must never
 * see or change each other's data, in any area of the API. Also covers invites, the sign-up setting, the platform
 * administrator (who runs the app but sees no finances), export and deleting a household.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "app.security.registration-mode=INVITE_ONLY")
@Testcontainers(disabledWithoutDocker = true)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class HouseholdIsolationIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    static final byte[] PDF = "%PDF-1.7\n% synthetic statement\n%%EOF".getBytes(StandardCharsets.US_ASCII);
    static long infy, fund, farmBond;
    static Family a, b;

    /** Everything one family owns, created through the API. */
    static final class Family {
        String token;
        long userId, asha, account, txn, sip, netWorth, watchlist, document, group, job, mapping;
    }

    @Test @Order(1)
    void firstAccountRunsThePlatformAndInvitesTheSecondFamily() throws Exception {
        var status = call(get("/api/v1/auth/registration-status"), null, null, 200);
        assertThat(status.get("bootstrapRequired").asBoolean()).isTrue();
        register("owner@example.test", "Owner-Pass-123", "Owner", "Shah family", null, 201);
        a = new Family();
        a.token = login("owner@example.test", "Owner-Pass-123");
        JsonNode me = call(get("/api/v1/auth/me"), a.token, null, 200);
        a.userId = me.get("id").asLong();
        assertThat(me.get("roles").toString()).contains("ADMIN", "PLATFORM_ADMIN");
        assertThat(call(get("/api/v1/household"), a.token, null, 200).get("name").asText()).isEqualTo("Shah family");

        // Sign-up is closed without an invite; terms must be accepted.
        status = call(get("/api/v1/auth/registration-status"), null, null, 200);
        assertThat(status.get("registrationOpen").asBoolean()).isFalse();
        assertThat(status.get("inviteRequired").asBoolean()).isTrue();
        assertThat(register("mehta@example.test", "Mehta-Pass-123", "Mehta", "Mehta family", null, 403).get("code").asText()).isEqualTo("REGISTRATION_CLOSED");

        JsonNode invite = call(post("/api/v1/platform/invites"), a.token, Map.of("note", "For the Mehtas"), 201);
        String raw = invite.get("token").asText();
        assertThat(invite.get("link").asText()).endsWith("/join/" + raw);
        assertThat(jdbc.queryForObject("select count(*) from household_invites where token_hash = ?", Integer.class, raw)).isZero();  // only a hash is kept
        assertThat(call(post("/api/v1/auth/invite-check"), null, Map.of("token", raw), 200).get("valid").asBoolean()).isTrue();

        Map<String, Object> noTerms = new HashMap<>(Map.of("email", "mehta@example.test", "password", "Mehta-Pass-123", "fullName", "Mehta", "inviteToken", raw));
        assertThat(call(post("/api/v1/auth/register"), null, noTerms, 422).get("code").asText()).isEqualTo("TERMS_REQUIRED");
        register("mehta@example.test", "Mehta-Pass-123", "Mehta", "Mehta family", raw, 201);
        // Single use.
        assertThat(call(post("/api/v1/auth/invite-check"), null, Map.of("token", raw), 200).get("valid").asBoolean()).isFalse();
        assertThat(register("third@example.test", "Third-Pass-123", "Third", null, raw, 403).get("code").asText()).isEqualTo("INVITE_INVALID");

        b = new Family();
        b.token = login("mehta@example.test", "Mehta-Pass-123");
        me = call(get("/api/v1/auth/me"), b.token, null, 200);
        b.userId = me.get("id").asLong();
        assertThat(me.get("roles").toString()).contains("ADMIN").doesNotContain("PLATFORM_ADMIN");
    }

    @Test @Order(2)
    void bothFamiliesBuildIdenticalLookingData() throws Exception {
        infy = call(post("/api/v1/instruments"), a.token, Map.of("assetType", "STOCK", "name", "Infosys Ltd", "symbol", "INFY", "exchange", "NSE"), 201).get("id").asLong();
        fund = call(post("/api/v1/instruments"), a.token, Map.of("assetType", "MUTUAL_FUND", "name", "Index Fund", "schemeCode", "999001"), 201).get("id").asLong();
        for (Family f : List.of(a, b)) {
            f.asha = call(post("/api/v1/family-members"), f.token, Map.of("fullName", "Asha", "relationship", "SELF"), 201).get("id").asLong();
            f.account = call(post("/api/v1/accounts"), f.token, Map.of("name", "Broker", "accountType", "DEMAT",
                    "owners", List.of(Map.of("familyMemberId", f.asha, "role", "PRIMARY"))), 201).get("id").asLong();
            f.txn = call(post("/api/v1/transactions"), f.token, Map.of("familyMemberId", f.asha, "accountId", f.account, "instrumentId", infy,
                    "type", "BUY", "tradeDate", "2024-01-10", "quantity", "10", "grossAmount", "10000", "charges", "0"), 201).get("id").asLong();
            f.sip = call(post("/api/v1/sips"), f.token, Map.of("familyMemberId", f.asha, "accountId", f.account, "instrumentId", fund,
                    "amount", "2000", "frequency", "MONTHLY", "dayOfMonth", 5, "startDate", "2024-01-05"), 201).get("id").asLong();
            f.netWorth = call(post("/api/v1/net-worth/items"), f.token, Map.of("familyMemberId", f.asha, "category", "PHYSICAL_GOLD", "name", "Gold coins"), 201).get("id").asLong();
            f.watchlist = call(post("/api/v1/watchlists"), f.token, Map.of("name", "Banks"), 201).get("id").asLong();
            f.group = call(post("/api/v1/family-groups"), f.token, Map.of("name", "Us", "memberIds", List.of(f.asha)), 201).get("id").asLong();
            f.document = upload(f.token, Map.of("familyMemberId", f.asha, "category", "CONTRACT_NOTE")).get("id").asLong();
            // An import naming "Asha" and "Broker" must resolve to this family's member and account only.
            JsonNode job = importCsv(f.token, """
                    member,account,type,trade_date,symbol,exchange,quantity,price,charges,external_reference
                    Asha,Broker,BUY,15/01/2024,INFY,NSE,1,1000,0,X1
                    """);
            f.job = job.get("id").asLong();
            assertThat(job.get("validRecords").asInt()).as(job.toString()).isEqualTo(1);
            JsonNode row = call(get("/api/v1/imports/" + f.job + "/records"), f.token, null, 200).get("content").get(0);
            assertThat(row.get("normalized").get("familyMemberId").asLong()).isEqualTo(f.asha);
            assertThat(row.get("normalized").get("accountId").asLong()).isEqualTo(f.account);
            f.mapping = call(post("/api/v1/imports/" + f.job + "/mappings"), f.token,
                    Map.of("type", "MEMBER", "sourceValue", "A. Shah", "targetId", f.asha), 200).get("id").asLong();
        }
    }

    @Test @Order(3)
    void neitherFamilyCanReachTheOther() throws Exception {
        for (Family me : List.of(a, b)) {
            Family other = me == a ? b : a;
            String t = me.token;
            assertThat(ids(call(get("/api/v1/family-members"), t, null, 200))).containsExactly(me.asha);
            denied(get("/api/v1/family-members/" + other.asha), t);
            denied(put("/api/v1/family-members/" + other.asha), t, Map.of("fullName", "Taken", "relationship", "SELF"));
            denied(delete("/api/v1/family-members/" + other.asha), t);
            assertThat(ids(call(get("/api/v1/family-groups"), t, null, 200))).containsExactly(me.group);
            denied(post("/api/v1/family-groups"), t, Map.of("name", "Sneaky", "memberIds", List.of(other.asha)));
            denied(put("/api/v1/family-groups/" + other.group), t, Map.of("name", "Mine", "memberIds", List.of(me.asha)));

            assertThat(ids(call(get("/api/v1/accounts"), t, null, 200))).containsExactly(me.account);
            denied(get("/api/v1/accounts/" + other.account), t);
            denied(put("/api/v1/accounts/" + other.account), t, Map.of("name", "Mine now", "accountType", "DEMAT",
                    "owners", List.of(Map.of("familyMemberId", me.asha, "role", "PRIMARY"))));
            denied(delete("/api/v1/accounts/" + other.account), t);
            denied(post("/api/v1/accounts"), t, Map.of("name", "X", "accountType", "DEMAT", "owners", List.of(Map.of("familyMemberId", other.asha, "role", "PRIMARY"))));

            assertThat(ids(call(get("/api/v1/transactions"), t, null, 200).get("content"))).containsExactly(me.txn);
            denied(get("/api/v1/transactions/" + other.txn), t);
            denied(get("/api/v1/transactions/" + other.txn + "/history"), t);
            denied(post("/api/v1/transactions"), t, Map.of("familyMemberId", other.asha, "accountId", other.account, "instrumentId", infy,
                    "type", "BUY", "tradeDate", "2024-02-10", "quantity", "1", "grossAmount", "100", "charges", "0"));
            denied(delete("/api/v1/transactions/" + other.txn), t, Map.of("reason", "not mine"));
            assertThat(text(get("/api/v1/transactions/export"), t)).doesNotContain("," + other.asha + "," + other.account + ",");

            denied(get("/api/v1/portfolio/summary?memberIds=" + other.asha), t);
            JsonNode holdings = call(get("/api/v1/portfolio/holdings?includeClosed=true"), t, null, 200);
            holdings.forEach(h -> assertThat(h.get("familyMemberId").asLong()).isEqualTo(me.asha));
            denied(get("/api/v1/portfolio/realized?memberIds=" + other.asha), t);
            denied(get("/api/v1/portfolio/history?memberIds=" + other.asha), t);
            denied(get("/api/v1/portfolio/day-change?memberIds=" + other.asha), t);
            denied(get("/api/v1/analytics/returns?memberIds=" + other.asha), t);
            denied(get("/api/v1/reports/capital-gains?fy=2024-25&memberIds=" + other.asha), t);
            denied(get("/api/v1/reports/dividends?fy=2024-25&memberIds=" + other.asha), t);
            assertThat(call(get("/api/v1/admin/holdings/reconciliation"), t, null, 200).toString()).doesNotContain("\"memberId\":" + other.asha + ",");

            assertThat(call(get("/api/v1/sips"), t, null, 200).toString()).doesNotContain("\"id\":" + other.sip + ",");
            denied(get("/api/v1/sips/" + other.sip), t);
            denied(post("/api/v1/sips/" + other.sip + "/pause"), t, Map.of("fromDate", "2024-03-01"));
            denied(delete("/api/v1/sips/" + other.sip), t);

            assertThat(call(get("/api/v1/net-worth"), t, null, 200).toString()).doesNotContain("\"id\":" + other.netWorth + ",");
            denied(get("/api/v1/net-worth/items/" + other.netWorth + "/values"), t);
            denied(post("/api/v1/net-worth/items/" + other.netWorth + "/values"), t, Map.of("asOf", "2024-01-01", "amount", "1"));

            assertThat(ids(call(get("/api/v1/watchlists"), t, null, 200).get("watchlists"))).containsExactly(me.watchlist);
            denied(post("/api/v1/watchlists/" + other.watchlist + "/items"), t, Map.of("instrumentId", infy));
            denied(delete("/api/v1/watchlists/" + other.watchlist), t);

            assertThat(ids(call(get("/api/v1/documents"), t, null, 200).get("content"))).containsExactly(me.document);
            denied(get("/api/v1/documents/" + other.document), t);
            denied(get("/api/v1/documents/" + other.document + "/download"), t);

            assertThat(ids(call(get("/api/v1/imports"), t, null, 200).get("content"))).containsExactly(me.job);
            denied(get("/api/v1/imports/" + other.job), t);
            denied(get("/api/v1/imports/" + other.job + "/records"), t);
            denied(post("/api/v1/imports/" + other.job + "/cancel"), t);
            assertThat(ids(call(get("/api/v1/imports/mappings"), t, null, 200))).containsExactly(me.mapping);
            denied(delete("/api/v1/imports/mappings/" + other.mapping), t);

            JsonNode users = call(get("/api/v1/admin/users"), t, null, 200);
            assertThat(ids(users)).containsExactly(me.userId);
            denied(put("/api/v1/admin/users/" + other.userId), t, Map.of("roles", List.of("READ_ONLY"), "enabled", false));
            denied(get("/api/v1/admin/users/" + other.userId + "/permissions"), t);
            denied(put("/api/v1/admin/users/" + me.userId + "/permissions"), t,
                    Map.of("permissions", List.of(Map.of("familyMemberId", other.asha, "canView", true, "canEdit", false))));

            JsonNode audit = call(get("/api/v1/audit-logs?size=200"), t, null, 200).get("content");
            assertThat(audit.size()).isPositive();
            audit.forEach(e -> assertThat(e.get("userId").isNull() || e.get("userId").asLong() == me.userId).as(e.toString()).isTrue());
        }
        // A mapping value is private: the same text maps to each family's own member.
        assertThat(jdbc.queryForObject("select count(*) from import_mappings where source_value = 'A. SHAH'", Integer.class)).isEqualTo(2);
    }

    @Test @Order(4)
    void onlyThePlatformAdministratorRunsTheInstallationAndSeesNoFinances() throws Exception {
        call(get("/api/v1/platform/households"), b.token, null, 403);
        call(post("/api/v1/platform/invites"), b.token, Map.of(), 403);
        call(get("/api/v1/admin/readiness"), b.token, null, 403);
        call(post("/api/v1/admin/holdings/rebuild"), b.token, null, 403);
        call(post("/api/v1/notifications/run-checks"), b.token, null, 403);
        // A family administrator cannot make themselves platform administrator.
        JsonNode self = call(put("/api/v1/admin/users/" + b.userId), b.token, Map.of("roles", List.of("ADMIN", "PLATFORM_ADMIN"), "enabled", true), 200);
        assertThat(self.get("roles").toString()).doesNotContain("PLATFORM_ADMIN");
        // A second administrator in the owner's own family cannot disable or demote the person who runs the app.
        call(post("/api/v1/admin/users"), a.token, Map.of("email", "admin2@example.test", "fullName", "Second admin", "temporaryPassword", "Admin2-Pass-123",
                "roles", List.of("ADMIN")), 201);
        String second = login("admin2@example.test", "Admin2-Pass-123");
        call(put("/api/v1/admin/users/" + a.userId), second, Map.of("roles", List.of("READ_ONLY"), "enabled", false), 403);
        call(get("/api/v1/auth/me"), a.token, null, 200);

        // A family admin can value a security only their family uses; a shared one is left to the platform admin.
        Map<String, Object> shared = Map.of("instrumentId", infy, "priceDate", "2024-06-28", "price", "1");
        assertThat(call(post("/api/v1/market-data/manual-prices"), b.token, shared, 422).get("code").asText()).isEqualTo("MANUAL_PRICE_SHARED");
        long privateCo = call(post("/api/v1/instruments"), b.token, Map.of("assetType", "STOCK", "name", "Mehta Private Ltd", "symbol", "MEHTAPVT", "exchange", "NSE"), 201).get("id").asLong();
        assertThat(call(post("/api/v1/market-data/manual-prices"), b.token, Map.of("instrumentId", privateCo, "priceDate", "2024-06-28", "price", "50"), 422)
                .get("code").asText()).isEqualTo("MANUAL_PRICE_NOT_HELD");
        call(post("/api/v1/transactions"), b.token, Map.of("familyMemberId", b.asha, "accountId", b.account, "instrumentId", privateCo,
                "type", "BUY", "tradeDate", "2024-01-10", "quantity", "5", "grossAmount", "200", "charges", "0"), 201);
        call(post("/api/v1/market-data/manual-prices"), b.token, Map.of("instrumentId", privateCo, "priceDate", "2024-06-28", "price", "50"), 201);
        call(post("/api/v1/market-data/manual-fx-rates"), b.token, Map.of("fromCurrency", "USD", "rateDate", "2024-06-28", "rate", "83"), 403);
        call(post("/api/v1/market-data/manual-prices"), a.token, shared, 201);   // the platform admin can

        // An instrument without a market identifier is private to the family that added it.
        JsonNode bond = call(post("/api/v1/instruments"), b.token, Map.of("assetType", "OTHER", "name", "Mehta Farm Bond"), 201);
        farmBond = bond.get("id").asLong();
        assertThat(bond.get("privateToFamily").asBoolean()).isTrue();
        assertThat(call(post("/api/v1/instruments"), a.token, Map.of("assetType", "STOCK", "name", "Listed Co", "symbol", "LISTEDCO", "exchange", "NSE"), 201)
                .get("privateToFamily").asBoolean()).isFalse();
        call(post("/api/v1/transactions"), b.token, Map.of("familyMemberId", b.asha, "accountId", b.account, "instrumentId", farmBond,
                "type", "BUY", "tradeDate", "2024-01-10", "quantity", "1", "grossAmount", "100000", "charges", "0"), 201);
        call(get("/api/v1/instruments/" + farmBond), a.token, null, 404);
        assertThat(call(get("/api/v1/instruments?q=Farm"), a.token, null, 200).get("content").size()).isZero();
        assertThat(call(get("/api/v1/instruments?q=Farm"), b.token, null, 200).get("content").size()).isEqualTo(1);
        call(post("/api/v1/transactions"), a.token, Map.of("familyMemberId", a.asha, "accountId", a.account, "instrumentId", farmBond,
                "type", "BUY", "tradeDate", "2024-01-10", "quantity", "1", "grossAmount", "1", "charges", "0"), 404);
        call(post("/api/v1/watchlists/" + a.watchlist + "/items"), a.token, Map.of("instrumentId", farmBond), 404);
        call(post("/api/v1/market-data/manual-prices"), a.token, Map.of("instrumentId", farmBond, "priceDate", "2024-06-28", "price", "1"), 404);
        assertThat(call(get("/api/v1/market-data/coverage"), a.token, null, 200).toString()).doesNotContain("Mehta Farm Bond");
        // The family edits its own private instrument, but not shared ones.
        call(put("/api/v1/instruments/" + farmBond), b.token, Map.of("assetType", "OTHER", "name", "Mehta Farm Bond 2030"), 200);
        call(put("/api/v1/instruments/" + infy), b.token, Map.of("assetType", "STOCK", "name", "Renamed", "symbol", "INFY", "exchange", "NSE"), 403);
        call(post("/api/v1/market-data/manual-prices"), b.token, Map.of("instrumentId", farmBond, "priceDate", "2024-06-28", "price", "105000"), 201);

        JsonNode families = call(get("/api/v1/platform/households"), a.token, null, 200);
        assertThat(families.size()).isEqualTo(2);
        Set<String> fields = new TreeSet<>();
        families.get(0).fieldNames().forEachRemaining(fields::add);
        assertThat(fields).containsExactlyInAnyOrder("id", "name", "createdAt", "members", "users", "lastSignIn");
        call(get("/api/v1/admin/readiness"), a.token, null, 200);

        // Switching sign-up open lets anyone create a family; switching back closes it again.
        assertThat(call(get("/api/v1/platform/signup"), a.token, null, 200).get("mode").asText()).isEqualTo("INVITE_ONLY");
        call(put("/api/v1/platform/signup"), a.token, Map.of("mode", "OPEN"), 200);
        assertThat(call(get("/api/v1/auth/registration-status"), null, null, 200).get("registrationOpen").asBoolean()).isTrue();
        register("open@example.test", "Open-Pass-1234", "Open", null, null, 201);
        call(put("/api/v1/platform/signup"), a.token, Map.of("mode", "INVITE_ONLY"), 200);
        assertThat(register("late@example.test", "Late-Pass-1234", "Late", null, null, 403).get("code").asText()).isEqualTo("REGISTRATION_CLOSED");
        String opened = login("open@example.test", "Open-Pass-1234");
        assertThat(call(get("/api/v1/household"), opened, null, 200).get("name").asText()).isEqualTo("My Family");
        assertThat(call(get("/api/v1/family-members"), opened, null, 200).size()).isZero();

        // A withdrawn invite cannot be used.
        JsonNode inv = call(post("/api/v1/platform/invites"), a.token, Map.of("validDays", 1), 201);
        call(delete("/api/v1/platform/invites/" + inv.get("invite").get("id").asLong()), a.token, null, 200);
        assertThat(register("revoked@example.test", "Revoked-Pass-1", "R", null, inv.get("token").asText(), 403).get("code").asText()).isEqualTo("INVITE_INVALID");
        assertThat(call(get("/api/v1/platform/invites"), a.token, null, 200).toString()).contains("REVOKED", "USED").doesNotContain("token");
    }

    @Test @Order(5)
    void aFamilyCanExportItsOwnDataOnly() throws Exception {
        var res = mvc.perform(get("/api/v1/household/export").header("Authorization", "Bearer " + b.token)).andReturn().getResponse();
        assertThat(res.getStatus()).isEqualTo(200);
        Map<String, String> files = new TreeMap<>();
        try (var zip = new ZipInputStream(new ByteArrayInputStream(res.getContentAsByteArray()))) {
            for (var e = zip.getNextEntry(); e != null; e = zip.getNextEntry()) files.put(e.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
        }
        assertThat(files).containsKeys("family_members.csv", "transactions.csv", "accounts.csv", "sip_plans.csv", "net_worth_items.csv", "README.txt",
                "private_instruments.csv", "private_instrument_prices.csv");
        assertThat(files.get("private_instruments.csv")).contains("Mehta Farm Bond 2030").doesNotContain("Infosys");
        assertThat(files.keySet()).anyMatch(k -> k.startsWith("documents/"));
        assertThat(firstColumn(files.get("family_members.csv"))).containsExactly(String.valueOf(b.asha));
        assertThat(firstColumn(files.get("transactions.csv"))).contains(String.valueOf(b.txn)).doesNotContain(String.valueOf(a.txn));
        assertThat(firstColumn(files.get("accounts.csv"))).containsExactly(String.valueOf(b.account));
        assertThat(files.get("users.csv")).doesNotContain("password").doesNotContain("owner@example.test");
        text(get("/api/v1/household/export"), login("open@example.test", "Open-Pass-1234"));
    }

    @Test @Order(6)
    void deletingAFamilyRemovesItsDataAndNothingElse() throws Exception {
        assertThat(call(post("/api/v1/household/delete"), b.token, Map.of("confirmName", "Mehta family", "password", "Wrong-Pass-123"), 403)
                .get("code").asText()).isEqualTo("PASSWORD_INCORRECT");
        assertThat(call(post("/api/v1/household/delete"), b.token, Map.of("confirmName", "Shah family", "password", "Mehta-Pass-123"), 422)
                .get("code").asText()).isEqualTo("CONFIRMATION_MISMATCH");
        // The family that runs the installation cannot delete itself while nobody else holds the platform role.
        assertThat(call(post("/api/v1/household/delete"), a.token, Map.of("confirmName", "Shah family", "password", "Owner-Pass-123"), 422)
                .get("code").asText()).isEqualTo("PLATFORM_ADMIN_HOUSEHOLD");

        Long hb = jdbc.queryForObject("select household_id from users where id = ?", Long.class, b.userId);
        call(post("/api/v1/household/delete"), b.token, Map.of("confirmName", "mehta family", "password", "Mehta-Pass-123"), 204);

        call(post("/api/v1/auth/login"), null, Map.of("email", "mehta@example.test", "password", "Mehta-Pass-123"), 401);
        for (String table : List.of("family_members", "users", "family_groups", "import_mappings", "audit_logs")) {
            assertThat(jdbc.queryForObject("select count(*) from " + table + " where household_id = ?", Integer.class, hb)).as(table).isZero();
        }
        assertThat(jdbc.queryForObject("select count(*) from ledger_transactions where id = ?", Integer.class, b.txn)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from investment_accounts where id = ?", Integer.class, b.account)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from documents where id = ?", Integer.class, b.document)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from households where id = ?", Integer.class, hb)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from instruments where id = ?", Integer.class, farmBond)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from market_prices where instrument_id = ?", Integer.class, farmBond)).isZero();

        // The other family is untouched, and shared instruments remain.
        call(get("/api/v1/family-members/" + a.asha), a.token, null, 200);
        call(get("/api/v1/transactions/" + a.txn), a.token, null, 200);
        text(get("/api/v1/documents/" + a.document + "/download"), a.token);
        call(get("/api/v1/instruments/" + infy), a.token, null, 200);
        assertThat(call(get("/api/v1/platform/households"), a.token, null, 200).size()).isEqualTo(2);
    }

    @Test @Order(7)
    void guessingThePasswordToDeleteAFamilyLocksTheAccount() throws Exception {
        String t = login("open@example.test", "Open-Pass-1234");
        Map<String, Object> wrong = Map.of("confirmName", "My Family", "password", "Guess-Pass-0000");
        for (int i = 0; i < 4; i++) call(post("/api/v1/household/delete"), t, wrong, 403);
        assertThat(call(post("/api/v1/household/delete"), t, wrong, 423).get("code").asText()).isEqualTo("ACCOUNT_LOCKED");
        // Even the right password is refused while locked, and the family is still there.
        call(post("/api/v1/household/delete"), t, Map.of("confirmName", "My Family", "password", "Open-Pass-1234"), 423);
        assertThat(jdbc.queryForObject("select count(*) from users where email = 'open@example.test'", Integer.class)).isEqualTo(1);
    }

    // ------------------------------------------------------------------------------------------ helpers

    private JsonNode register(String email, String password, String name, String household, String invite, int expected) throws Exception {
        Map<String, Object> body = new HashMap<>(Map.of("email", email, "password", password, "fullName", name, "acceptTerms", true));
        if (household != null) body.put("householdName", household);
        if (invite != null) body.put("inviteToken", invite);
        return call(post("/api/v1/auth/register"), null, body, expected);
    }

    private String login(String email, String password) throws Exception {
        return call(post("/api/v1/auth/login"), null, Map.of("email", email, "password", password), 200).get("accessToken").asText();
    }

    private void denied(MockHttpServletRequestBuilder b, String tok) throws Exception { denied(b, tok, null); }

    /** Another family's record is either "not found" or "no access"; it is never returned or changed. */
    private void denied(MockHttpServletRequestBuilder b, String tok, Object body) throws Exception {
        b = b.header("Authorization", "Bearer " + tok);
        if (body != null) b = b.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        var res = mvc.perform(b).andReturn().getResponse();
        assertThat(res.getStatus()).as(res.getContentAsString()).isIn(403, 404);
    }

    private JsonNode call(MockHttpServletRequestBuilder b, String tok, Object body, int expected) throws Exception {
        if (expected < 0) return null;
        if (tok != null) b = b.header("Authorization", "Bearer " + tok);
        if (body != null) b = b.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        var res = mvc.perform(b).andReturn().getResponse();
        assertThat(res.getStatus()).as(res.getContentAsString()).isEqualTo(expected);
        String content = res.getContentAsString(StandardCharsets.UTF_8);
        return content.isBlank() ? json.nullNode() : json.readTree(content);
    }

    private JsonNode upload(String tok, Map<String, Object> meta) throws Exception {
        var res = mvc.perform(multipart("/api/v1/documents")
                .file(new MockMultipartFile("file", "statement.pdf", "application/pdf", PDF))
                .file(new MockMultipartFile("meta", "", MediaType.APPLICATION_JSON_VALUE, json.writeValueAsBytes(meta)))
                .header("Authorization", "Bearer " + tok)).andReturn().getResponse();
        assertThat(res.getStatus()).as(res.getContentAsString()).isEqualTo(201);
        return json.readTree(res.getContentAsString(StandardCharsets.UTF_8));
    }

    private JsonNode importCsv(String tok, String csv) throws Exception {
        var res = mvc.perform(multipart("/api/v1/imports")
                .file(new MockMultipartFile("file", "trades.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8)))
                .file(new MockMultipartFile("settings", "", MediaType.APPLICATION_JSON_VALUE, json.writeValueAsBytes(Map.of("preset", "TEMPLATE"))))
                .header("Authorization", "Bearer " + tok)).andReturn().getResponse();
        assertThat(res.getStatus()).as(res.getContentAsString()).isEqualTo(200);
        return json.readTree(res.getContentAsString(StandardCharsets.UTF_8));
    }

    private String text(MockHttpServletRequestBuilder b, String tok) throws Exception {
        var res = mvc.perform(b.header("Authorization", "Bearer " + tok)).andReturn().getResponse();
        assertThat(res.getStatus()).isEqualTo(200);
        return res.getContentAsString(StandardCharsets.UTF_8);
    }

    private static List<Long> ids(JsonNode list) {
        List<Long> out = new ArrayList<>();
        list.forEach(n -> out.add(n.get("id").asLong()));
        return out;
    }

    private static List<String> firstColumn(String csv) {
        return csv.lines().skip(1).filter(l -> !l.isBlank()).map(l -> l.substring(0, l.indexOf(','))).toList();
    }
}
