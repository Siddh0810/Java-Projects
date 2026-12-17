package com.familywealth.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.LocalDate;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Watchlists against PostgreSQL: performance from price history, alerts firing on new prices, and privacy between users. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class WatchlistIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    static String admin, user;
    static long stock, list, item, above, down;
    static final LocalDate TODAY = LocalDate.now();

    @Test @Order(1)
    void setUp() throws Exception {
        call(post("/api/v1/auth/register"), null, Map.of("email", "admin@example.test", "password", "Admin-Pass-123", "fullName", "Admin", "acceptTerms", true), 201);
        admin = login("admin@example.test", "Admin-Pass-123");
        call(post("/api/v1/admin/users"), admin, Map.of("email", "user@example.test", "fullName", "User", "temporaryPassword", "User-Pass-1234",
                "roles", new String[]{"FAMILY_MEMBER"}), 201);
        user = login("user@example.test", "User-Pass-1234");
        stock = call(post("/api/v1/instruments"), admin, Map.of("assetType", "STOCK", "name", "Beta Bank", "symbol", "BETABANK", "exchange", "NSE"), 201).get("id").asLong();
        price(TODAY.minusDays(368), "80");                                   // 2 days before the 1-year mark
        price(TODAY.minusDays(1), "100");
    }

    @Test @Order(2)
    void watchlistShowsPriceAndPerformance() throws Exception {
        list = call(post("/api/v1/watchlists"), user, Map.of("name", "Banks"), 201).get("id").asLong();
        call(post("/api/v1/watchlists"), user, Map.of("name", "banks"), 409);                         // names are unique per user
        item = call(post("/api/v1/watchlists/" + list + "/items"), user, Map.of("instrumentId", stock, "notes", "Watch results"), 201).get("id").asLong();
        call(post("/api/v1/watchlists/" + list + "/items"), user, Map.of("instrumentId", stock), 409);
        JsonNode it = call(get("/api/v1/watchlists"), user, null, 200).get("watchlists").get(0).get("items").get(0);
        assertThat(it.get("price").decimalValue()).isEqualByComparingTo("100");
        assertThat(it.get("addedPrice").decimalValue()).isEqualByComparingTo("100");
        assertThat(it.get("returns").get("1Y").decimalValue()).isEqualByComparingTo("25.00");     // 80 -> 100
        assertThat(it.get("returns").has("1M")).isFalse();                                          // no price a month back: blank
        assertThat(call(get("/api/v1/watchlists/items/" + item + "/history?from=" + TODAY.minusYears(2)), user, null, 200).size()).isEqualTo(2);
    }

    @Test @Order(3)
    void alertsFireWhenANewPriceArrives() throws Exception {
        above = call(post("/api/v1/watchlists/items/" + item + "/alerts"), user, Map.of("kind", "PRICE_ABOVE", "threshold", "110", "note", "Book profit?"), 201).get("id").asLong();
        down = call(post("/api/v1/watchlists/items/" + item + "/alerts"), user, Map.of("kind", "DAY_MOVE_DOWN", "threshold", "5"), 201).get("id").asLong();
        call(post("/api/v1/watchlists/items/" + item + "/alerts"), user, Map.of("kind", "DAY_MOVE", "threshold", "150"), 422);
        assertThat(call(get("/api/v1/notifications"), user, null, 200).get("unread").asLong()).isZero();

        price(TODAY, "112");                                                                         // +12%: crosses 110, not a fall

        JsonNode inbox = call(get("/api/v1/notifications"), user, null, 200);
        assertThat(inbox.get("unread").asLong()).isEqualTo(1);
        assertThat(inbox.get("items").get(0).get("title").asText()).contains("Beta Bank").contains("112.00").contains("110.00");
        assertThat(inbox.get("items").get(0).get("body").asText()).contains("nothing was bought or sold");
        JsonNode it = call(get("/api/v1/watchlists"), user, null, 200).get("watchlists").get(0).get("items").get(0);
        assertThat(it.get("dayChangePct").decimalValue()).isEqualByComparingTo("12.00");
        assertThat(it.get("sinceAddedPct").decimalValue()).isEqualByComparingTo("12.00");
        JsonNode fired = it.get("alerts").get(0);
        assertThat(fired.get("active").asBoolean()).isFalse();                                      // one-shot until re-armed
        assertThat(fired.get("lastTriggeredPrice").decimalValue()).isEqualByComparingTo("112");
        assertThat(it.get("alerts").get(1).get("triggerCount").asInt()).isZero();
        assertThat(call(put("/api/v1/watchlists/alerts/" + above), user, Map.of("kind", "PRICE_ABOVE", "threshold", "120", "active", true), 200)
                .get("active").asBoolean()).isTrue();
        assertThat(call(get("/api/v1/notifications"), admin, null, 200).get("unread").asLong()).isZero();   // only the owner is told
    }

    @Test @Order(4)
    void otherUsersCannotSeeOrChangeIt() throws Exception {
        assertThat(call(get("/api/v1/watchlists"), admin, null, 200).get("watchlists").size()).isZero();
        call(get("/api/v1/watchlists/items/" + item + "/history"), admin, null, 404);
        call(delete("/api/v1/watchlists/alerts/" + down), admin, null, 404);
        call(post("/api/v1/watchlists/" + list + "/items"), admin, Map.of("instrumentId", stock), 404);
        long n = call(get("/api/v1/notifications"), user, null, 200).get("items").get(0).get("id").asLong();
        call(post("/api/v1/notifications/" + n + "/read"), admin, null, 404);
    }

    @Test @Order(5)
    void readRemoveAndDelete() throws Exception {
        call(post("/api/v1/notifications/read-all"), user, null, 200);
        assertThat(call(get("/api/v1/notifications"), user, null, 200).get("unread").asLong()).isZero();
        call(delete("/api/v1/watchlists/items/" + item), user, null, 204);
        call(delete("/api/v1/watchlists/alerts/" + down), user, null, 404);                       // went with the item
        call(delete("/api/v1/watchlists/" + list), user, null, 204);
        assertThat(call(get("/api/v1/watchlists"), user, null, 200).get("watchlists").size()).isZero();
    }

    private void price(LocalDate d, String p) throws Exception {
        call(post("/api/v1/market-data/manual-prices"), admin, Map.of("instrumentId", stock, "priceDate", d.toString(), "price", p), 201);
    }

    private String login(String email, String password) throws Exception {
        return call(post("/api/v1/auth/login"), null, Map.of("email", email, "password", password), 200).get("accessToken").asText();
    }

    private JsonNode call(MockHttpServletRequestBuilder b, String tok, Object body, int expected) throws Exception {
        if (tok != null) b = b.header("Authorization", "Bearer " + tok);
        if (body != null) b = b.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        var res = mvc.perform(b).andReturn().getResponse();
        assertThat(res.getStatus()).as(res.getContentAsString()).isEqualTo(expected);
        String content = res.getContentAsString();
        return content.isBlank() ? json.nullNode() : json.readTree(content);
    }
}
