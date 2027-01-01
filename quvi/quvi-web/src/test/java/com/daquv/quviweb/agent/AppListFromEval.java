package com.daquv.quviweb.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
 * boundary — the list screen and the rail are answered here from the agent's apps and the person's marks: one GET each, the
 * search, order and page done on this server, an app read by id, and every write (pins, folders, stars, opens, share) left
 * to the agent. The shell is served at the list screen's path.
 *
 * Rule: QAP-C7, QAP-C8
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AppListFromEval {

    private static final FakeAgent AGENT = start();
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String HASH = "c".repeat(64);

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

    private static Map<String, Object> app(String id, String name, String madeBy, String changedAt) {
        Map<String, Object> app = new LinkedHashMap<>();
        app.put("id", id);
        app.put("name", name);
        app.put("bundleHash", HASH);
        if (madeBy != null) {
            app.put("madeBy", madeBy);
            app.put("visibility", "PERSONAL");
            app.put("editable", madeBy.equals("u1"));
        }
        if (changedAt != null) {
            app.put("changedAt", changedAt);
        }
        return app;
    }

    @BeforeEach
    void agentsAnswers() throws Exception {
        AGENT.appsBody = JSON.writeValueAsString(Map.of("items", List.of(
                app("mine-a", "Zeta notes", "u1", "2026-12-03T00:00:00Z"),
                app("mine-b", "alpha notes", "u1", "2026-12-01T00:00:00Z"),
                app("theirs", "Shared board", "u2", "2026-12-05T00:00:00Z"),
                app("org", "Org tracker", null, null),
                app("pick", "Market pick", null, null))));
        AGENT.personBody = "{\"userId\":\"u1\",\"starred\":\"org\","
                + "\"marks\":[{\"appId\":\"mine-a\",\"pinned\":true,\"openedAt\":\"2026-12-10T00:00:00Z\"},"
                + "{\"appId\":\"theirs\",\"pinned\":false,\"openedAt\":\"2026-12-11T00:00:00Z\"},"
                + "{\"appId\":\"deleted\",\"pinned\":true,\"openedAt\":\"2026-12-12T00:00:00Z\"}],"
                + "\"picked\":[\"pick\"],\"folders\":[{\"id\":\"f1\",\"name\":\"Work\",\"appIds\":[\"mine-b\",\"deleted\"]}]}";
        AGENT.personStatus = 200;
        AGENT.appsStatus = 200;
    }

    private ResponseEntity<String> exchange(HttpMethod method, String path, String body) {
        HttpHeaders headers = new HttpHeaders();
        headers.add("Authorization", "Bearer person-1");
        headers.add("Content-Type", "application/json");
        return http.exchange(path, method, new HttpEntity<>(body, headers), String.class);
    }

    private JsonNode read(String path) throws Exception {
        ResponseEntity<String> res = exchange(HttpMethod.GET, path, null);
        assertThat(res.getStatusCode().value()).as(path).isEqualTo(200);
        return JSON.readTree(res.getBody());
    }

    private static List<String> ids(JsonNode items) {
        List<String> ids = new ArrayList<>();
        items.forEach(item -> ids.add(item.get("id").asText()));
        return ids;
    }

    @Test
    void aSearchOrderAndPageAreAnsweredInOneGetWithTheCountsAndFolders() throws Exception {
        int product = read("/api/apps?group=product&size=100").get("total").asInt();

        JsonNode page = read("/api/apps?q=notes&order=name&size=1&page=2");

        assertThat(ids(page.get("items"))).containsExactly("mine-a");
        assertThat(page.get("total").asInt()).isEqualTo(2);
        assertThat(page.get("page").asInt()).isEqualTo(2);
        assertThat(page.get("size").asInt()).isEqualTo(1);
        assertThat(page.get("counts").toString()).isEqualTo(
                "{\"all\":2,\"mine\":2,\"shared\":0,\"product\":0,\"organization\":0,\"managed\":0,\"hidden\":0}");
        assertThat(page.get("openable").asInt()).isEqualTo(5 + product);
        assertThat(page.get("folders").get(0).toString()).isEqualTo("{\"id\":\"f1\",\"name\":\"Work\",\"appIds\":[\"mine-b\",\"deleted\"]}");
        assertThat(AGENT.personRequestLine.get()).isEqualTo("GET /api/app-person");
        assertThat(AGENT.personHeaders.get()).containsEntry("authorization", "Bearer person-1");
    }

    @Test
    void aListedAppCarriesTheGroupAndThePersonsMarks() throws Exception {
        JsonNode page = read("/api/apps?group=mine&order=opened");
        JsonNode first = page.get("items").get(0);

        assertThat(ids(page.get("items"))).containsExactly("mine-a", "mine-b");
        assertThat(first.get("group").asText()).isEqualTo("mine");
        assertThat(first.get("madeBy").asText()).isEqualTo("u1");
        assertThat(first.get("visibility").asText()).isEqualTo("PERSONAL");
        assertThat(first.get("editable").asBoolean()).isTrue();
        assertThat(first.get("changedAt").asText()).isEqualTo("2026-12-03T00:00:00Z");
        assertThat(first.get("openedAt").asText()).isEqualTo("2026-12-10T00:00:00Z");
        assertThat(first.get("pinned").asBoolean()).isTrue();
        assertThat(first.get("starred").asBoolean()).isFalse();
        assertThat(first.get("folderId").isNull()).isTrue();
        assertThat(page.get("items").get(1).get("folderId").asText()).isEqualTo("f1");
        assertThat(AGENT.personRequestLine.get()).isEqualTo("GET /api/app-person");
    }

    @Test
    void theProductsAppsAreGroupedAsProductAndTheFolderFilterTakesNone() throws Exception {
        JsonNode product = read("/api/apps?group=product");
        JsonNode unfiled = read("/api/apps?folder=none&q=notes");

        assertThat(ids(product.get("items"))).contains("hello");
        assertThat(product.get("items").get(0).get("group").asText()).isEqualTo("product");
        assertThat(ids(unfiled.get("items"))).containsExactly("mine-a");
    }

    @Test
    void aGroupOrOrderItDoesNotKnowIs400() {
        assertThat(exchange(HttpMethod.GET, "/api/apps?group=all", null).getStatusCode().value()).isEqualTo(400);
        assertThat(exchange(HttpMethod.GET, "/api/apps?order=newest", null).getStatusCode().value()).isEqualTo(400);
    }

    @Test
    void theRailHoldsTheFirstScreenPinnedPickedAndRecentAppsOnceEachAndNotWhatCannotBeOpened() throws Exception {
        JsonNode rail = read("/api/apps/rail");

        assertThat(ids(rail.get("items"))).containsExactly("org", "mine-a", "pick", "theirs");
        assertThat(rail.get("items").findValuesAsText("place")).containsExactly("first", "pinned", "pinned", "recent");
        assertThat(rail.get("recentApps").asInt()).isEqualTo(5);
        assertThat(rail.get("items").get(0).get("starred").asBoolean()).isTrue();
        assertThat(AGENT.personRequestLine.get()).isEqualTo("GET /api/app-person");
    }

    @Test
    void anAppIsReadByIdAndAnUnknownOneIs404ButHostAndRailKeepTheirPaths() throws Exception {
        JsonNode one = read("/api/apps/theirs");

        assertThat(one.get("id").asText()).isEqualTo("theirs");
        assertThat(one.get("group").asText()).isEqualTo("shared");
        assertThat(exchange(HttpMethod.GET, "/api/apps/deleted", null).getStatusCode().value()).isEqualTo(404);
        assertThat(read("/api/apps/hello").get("group").asText()).isEqualTo("product");
        assertThat(read("/api/apps/host").has("origin")).isTrue();
        assertThat(read("/api/apps/rail").has("items")).isTrue();
    }

    @Test
    void theWritesAndTheShareReadGoToTheAgentAsTheyAre() {
        Map<String, String> writes = Map.of(
                "/api/app-pins", "{\"appId\":\"mine-a\"}",
                "/api/app-pins/delete", "{\"appId\":\"mine-a\"}",
                "/api/app-hides", "{\"appId\":\"theirs\"}",
                "/api/app-hides/delete", "{\"appId\":\"theirs\"}",
                "/api/app-folders", "{\"folders\":[]}",
                "/api/app-stars", "{\"appId\":\"mine-a\"}");
        writes.forEach((path, body) -> {
            ResponseEntity<String> res = exchange(HttpMethod.POST, path, body);

            assertThat(res.getStatusCode().value()).as(path).isEqualTo(201);
            assertThat(AGENT.receivedRequestLine.get()).as(path).isEqualTo("POST " + path);
            assertThat(AGENT.receivedBody.get()).as(path).isEqualTo(body);
            assertThat(AGENT.receivedHeaders.get()).as(path).containsEntry("authorization", "Bearer person-1");
        });

        for (String path : new String[] {"/api/apps/mine-a/opens", "/api/apps/mine-a", "/api/apps/mine-a/copy"}) {
            AGENT.appsBody = "{\"wrote\":true}";
            assertThat(exchange(HttpMethod.POST, path, "{}").getBody()).as(path).isEqualTo("{\"wrote\":true}");
            assertThat(AGENT.appsRequestLine.get()).isEqualTo("POST " + path);
        }
        AGENT.appsBody = "{\"visibility\":\"GROUPS\",\"sharedWith\":[],\"sharedWithGroups\":[\"8123456789012345678\"]}";
        ResponseEntity<String> share = exchange(HttpMethod.GET, "/api/apps/mine-a/share", null);
        assertThat(share.getBody()).isEqualTo(AGENT.appsBody);
        assertThat(AGENT.appsRequestLine.get()).isEqualTo("GET /api/apps/mine-a/share");
    }

    @Test
    void aShareToGroupsGoesToTheAgentWithItsGroupIdsAsTextAndTheGroupsTheCallerMayPickAreTheAgents() {
        String body = "{\"visibility\":\"GROUPS\",\"sharedWith\":[],\"sharedWithGroups\":[\"8123456789012345678\"]}";
        AGENT.appsBody = "{\"id\":\"mine-a\"}";
        exchange(HttpMethod.POST, "/api/apps/mine-a/share", body);
        assertThat(AGENT.appsRequestLine.get()).isEqualTo("POST /api/apps/mine-a/share");
        assertThat(AGENT.appsRequestBody.get()).isEqualTo(body);

        AGENT.appsBody = "{\"items\":[{\"id\":\"8123456789012345678\",\"name\":\"Sales\"}]}";
        ResponseEntity<String> groups = exchange(HttpMethod.GET, "/api/apps/share-groups", null);
        assertThat(groups.getStatusCode().value()).isEqualTo(200);
        assertThat(groups.getBody()).isEqualTo(AGENT.appsBody);
        assertThat(AGENT.appsRequestLine.get()).isEqualTo("GET /api/apps/share-groups");
        assertThat(AGENT.appsHeaders.get()).containsEntry("authorization", "Bearer person-1");
    }
}
