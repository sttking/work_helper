package com.daquv.quviweb.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * incident — 2026-12-29, right after a deployment the agent answered too slowly, and the sidebar stood with no app: a list that
 * could not be read must say so instead of passing for "no apps", an app that could not be looked up is not "not found", and
 * one person's failed read must not empty another person's list.
 *
 * Rule: QAP-C7, QAP-C8
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "quvi.web.agent-connect-timeout-ms=400")
class AppsAgentSlowTest {

    private static final FakeAgent AGENT = start();
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final long TOO_SLOW_MS = 1_200;

    private static FakeAgent start() {
        try {
            return new FakeAgent();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void agent(DynamicPropertyRegistry registry) {
        registry.add("quvi.web.agent-url", AGENT::url);
    }

    @AfterAll
    static void stop() {
        AGENT.close();
    }

    @Autowired
    TestRestTemplate http;

    // Each test asks as people no other test asked as: a failed read is remembered for the person for a while.
    private final String person = "Bearer " + UUID.randomUUID();
    private final String another = "Bearer " + UUID.randomUUID();

    @BeforeEach
    void anAgentWithOnePinnedApp() {
        AGENT.appsDelayMs = 0;
        AGENT.personDelayMs = 0;
        AGENT.meDelayMs = 0;
        AGENT.appsBody = "{\"items\":[{\"id\":\"ledger\",\"name\":\"Ledger\",\"bundleHash\":\"" + "a".repeat(64) + "\",\"madeBy\":\"u1\"}]}";
        AGENT.personBody = "{\"userId\":\"u1\",\"marks\":[{\"appId\":\"ledger\",\"pinned\":true}],\"picked\":[],\"folders\":[]}";
    }

    private ResponseEntity<String> get(String path, String authorization) {
        HttpHeaders headers = new HttpHeaders();
        headers.add("Authorization", authorization);
        return http.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), String.class);
    }

    private JsonNode read(String path, String authorization) throws Exception {
        ResponseEntity<String> answer = get(path, authorization);
        assertThat(answer.getStatusCode().value()).isEqualTo(200);
        return JSON.readTree(answer.getBody());
    }

    private static List<String> ids(JsonNode list) {
        return list.path("items").findValuesAsText("id");
    }

    @Test
    void aRailWhoseAppsCouldNotBeReadSaysSoAndOneThatWasReadDoesNot() throws Exception {
        AGENT.appsDelayMs = TOO_SLOW_MS;
        JsonNode unread = read("/api/apps/rail", person);
        AGENT.appsDelayMs = 0;
        JsonNode whole = read("/api/apps/rail", another);

        assertThat(ids(unread)).isEmpty();
        assertThat(unread.path("incomplete").asBoolean()).isTrue();
        assertThat(ids(whole)).containsExactly("ledger");
        assertThat(whole.has("incomplete")).isFalse();
    }

    @Test
    void aRailWhosePinsCouldNotBeReadSaysSo() throws Exception {
        AGENT.personDelayMs = TOO_SLOW_MS;

        JsonNode unread = read("/api/apps/rail", person);

        assertThat(ids(unread)).isEmpty();
        assertThat(unread.path("incomplete").asBoolean()).isTrue();
    }

    @Test
    void aListThatCouldNotBeReadStillHoldsTheProductsAppsAndSaysItIsNotTheWhole() throws Exception {
        AGENT.appsDelayMs = TOO_SLOW_MS;

        JsonNode unread = read("/api/apps", person);

        assertThat(ids(unread)).contains("hello").doesNotContain("ledger");
        assertThat(unread.path("incomplete").asBoolean()).isTrue();
    }

    // The app of the first screen and an app opened by its address are looked up one by one.
    @Test
    void anAppThatCouldNotBeLookedUpIsNotAnAppThePersonDoesNotHave() {
        AGENT.appsDelayMs = TOO_SLOW_MS;
        assertThat(get("/api/apps/ledger", person).getStatusCode().value()).isEqualTo(503);
        assertThat(get("/api/apps/hello", person).getStatusCode().value()).as("the product's own app is known without the agent").isEqualTo(200);

        AGENT.appsDelayMs = 0;
        assertThat(get("/api/apps/ledger", another).getStatusCode().value()).isEqualTo(200);
        assertThat(get("/api/apps/gone", another).getStatusCode().value()).isEqualTo(404);
    }

    @Test
    void aProductAppHeldBackForWantOfTheRolesIsNotSaidToBeNone() throws Exception {
        AGENT.meDelayMs = TOO_SLOW_MS;

        assertThat(read("/api/apps", person).path("incomplete").asBoolean()).isTrue();
        assertThat(get("/api/apps/admin", person).getStatusCode().value()).isEqualTo(503);
    }
}
