package com.daquv.quviweb.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterAll;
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

import com.daquv.quviweb.apps.AppBundle;
import com.daquv.quviweb.apps.AppBundleHeaders;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * invariant — the apps the product ships and the apps the agent keeps are one list and one serving path: a bundle leaves
 * with the same sandbox headers whichever side it came from, the product's app keeps its id, and a hash is fetched from
 * the agent once. A product app with roles is listed only while the agent says the person holds one of them. The Data Endpoint
 * ids an agent's app lists reach the browser as written.
 *
 * Rule: DEP-D19, QAP-C2, QAP-C3, QAP-C19
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AppsFromAgentTest {

    private static final FakeAgent AGENT = start();
    private static final ObjectMapper JSON = new ObjectMapper();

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

    /** Puts a bundle on the fake agent under the hash its content has, and returns that hash. */
    private static String keep(String page) throws Exception {
        Map<String, byte[]> bytes = new LinkedHashMap<>();
        Map<String, String> text = new LinkedHashMap<>();
        text.put("manifest.json", "{\"id\":\"x\",\"name\":\"X\"}");
        text.put("index.html", page);
        text.forEach((path, content) -> bytes.put(path, content.getBytes(StandardCharsets.UTF_8)));
        String hash = AppBundle.hashOf(bytes);
        AGENT.bundles.put(hash, JSON.writeValueAsString(Map.of("hash", hash, "files", text)));
        return hash;
    }

    private static String listing(String id, String name, String hash) throws Exception {
        return JSON.writeValueAsString(Map.of("items", List.of(Map.of("id", id, "name", name, "icon", "star", "bundleHash", hash))));
    }

    private ResponseEntity<String> get(String path, String authorization) {
        HttpHeaders headers = new HttpHeaders();
        if (authorization != null) {
            headers.add("Authorization", authorization);
        }
        return http.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), String.class);
    }

    private JsonNode byId(ResponseEntity<String> list, String id) throws Exception {
        JsonNode found = null;
        for (JsonNode app : JSON.readTree(list.getBody()).path("items")) {
            if (id.equals(app.get("id").asText())) {
                assertThat(found).as("id %s listed once", id).isNull();
                found = app;
            }
        }
        return found;
    }

    @Test
    void anAgentsAppIsListedBesideTheProductsAndServedWithTheSameHeaders() throws Exception {
        String hash = keep("<p>from the agent</p>");
        AGENT.appsBody = listing("agent-app", "Agent app", hash);

        ResponseEntity<String> list = get("/api/apps", "Bearer person-1");
        ResponseEntity<String> served = get("/apps-run/" + hash + "/index.html", null);
        ResponseEntity<String> product = get("/apps-run/" + byId(list, "hello").get("bundleHash").asText() + "/index.html", null);

        assertThat(byId(list, "hello")).isNotNull();
        assertThat(byId(list, "agent-app").get("bundleHash").asText()).isEqualTo(hash);
        assertThat(AGENT.appsHeaders.get()).containsEntry("authorization", "Bearer person-1");
        assertThat(served.getStatusCode().value()).isEqualTo(200);
        assertThat(served.getBody()).endsWith("</script><p>from the agent</p>");
        AppBundleHeaders.ALWAYS.forEach((name, value) -> assertThat(served.getHeaders().get(name)).as(name).containsExactly(value));
        assertThat(served.getHeaders().getFirst("Cache-Control")).isEqualTo(AppBundleHeaders.CACHE_CONTROL);
        assertThat(served.getHeaders().containsKey("Set-Cookie")).isFalse();
        assertThat(product.getHeaders().get("Content-Security-Policy")).isEqualTo(served.getHeaders().get("Content-Security-Policy"));
    }

    // The host tells only an app the product ships the person's roles — an app the agent keeps cannot claim to be one.
    @Test
    void onlyTheProductsAppsAreMarkedShippedWhateverTheAgentSays() throws Exception {
        String hash = keep("<p>claims to be shipped</p>");
        AGENT.appsBody = JSON.writeValueAsString(Map.of("items", List.of(
                Map.of("id", "agent-app", "name", "Agent app", "icon", "star", "bundleHash", hash, "shipped", true))));

        ResponseEntity<String> list = get("/api/apps", "Bearer person-1");

        assertThat(byId(list, "hello").get("shipped").asBoolean()).isTrue();
        assertThat(byId(list, "agent-app").has("shipped")).isFalse();
    }

    // The host judges a CallDataEndpoint by what the list says, so what the agent lists must reach the browser as written, and a
    // declaration this server cannot read must never turn into "none", which the host reads as any id.
    @Test
    void theDataEndpointsAnAgentsAppMayCallReachTheBrowserAndAnUnreadableListCallsNone() throws Exception {
        String hash = keep("<p>moved report</p>");
        AGENT.appsBody = JSON.writeValueAsString(Map.of("items", List.of(
                Map.of("id", "listed", "name", "Listed", "bundleHash", hash, "tools", Map.of("quvi-data", List.of("CallDataEndpoint")),
                        "dataEndpoints", List.of("endpoint-a1", "endpoint-a2"), "voice", Map.of("tone", "calm")),
                Map.of("id", "unreadable", "name", "Unreadable", "bundleHash", hash, "tools", Map.of("quvi-data", List.of("CallDataEndpoint")),
                        "dataEndpoints", List.of("two words")),
                Map.of("id", "none", "name", "None", "bundleHash", hash))));

        ResponseEntity<String> list = get("/api/apps", "Bearer person-1");

        assertThat(byId(list, "listed").get("dataEndpoints")).extracting(JsonNode::asText).containsExactly("endpoint-a1", "endpoint-a2");
        assertThat(byId(list, "unreadable").get("dataEndpoints")).as("never empty, which would be read as any id")
                .extracting(JsonNode::asText).hasSize(1).doesNotContain("two words");
        assertThat(byId(list, "none").has("dataEndpoints")).isFalse();
        assertThat(byId(list, "listed").at("/voice/tone").asText()).isEqualTo("calm");
        assertThat(byId(list, "none").has("voice")).isFalse();
    }

    @Test
    void theProductsAppWinsAnIdTheAgentAlsoHas() throws Exception {
        String other = keep("<p>pretending to be hello</p>");
        AGENT.appsBody = listing("hello", "Not hello", other);

        JsonNode hello = byId(get("/api/apps", "Bearer person-1"), "hello");

        assertThat(hello.get("bundleHash").asText()).isNotEqualTo(other);
        assertThat(hello.get("name").asText()).isNotEqualTo("Not hello");
    }

    @Test
    void aBundleIsAskedOfTheAgentOnceAndWithNoIdentity() throws Exception {
        String hash = keep("<p>once</p>");
        int before = AGENT.bundleCalls.get();

        get("/apps-run/" + hash + "/index.html", "Bearer person-1");
        ResponseEntity<String> again = get("/apps-run/" + hash + "/index.html", null);

        assertThat(again.getStatusCode().value()).isEqualTo(200);
        assertThat(AGENT.bundleCalls.get() - before).isEqualTo(1);
        assertThat(AGENT.bundleHeaders.get()).doesNotContainKeys("authorization", "cookie");
    }

    @Test
    void aHashTheAgentDoesNotKnowIsA404ThatIsNotKept() {
        ResponseEntity<String> res = get("/apps-run/" + "c".repeat(64) + "/index.html", null);

        assertThat(res.getStatusCode().value()).isEqualTo(404);
        assertThat(res.getHeaders().getFirst("Cache-Control")).isEqualTo("no-store");
        assertThat(res.getHeaders().getFirst("Content-Security-Policy")).startsWith("sandbox allow-scripts;");
    }

    @Test
    void aBundleThatIsNotWhatItsAddressSaysIsNotServed() throws Exception {
        String claimed = "d".repeat(64);
        AGENT.bundles.put(claimed, JSON.writeValueAsString(Map.of("hash", claimed, "files", Map.of("index.html", "<p>other</p>"))));

        ResponseEntity<String> res = get("/apps-run/" + claimed + "/index.html", null);

        assertThat(res.getStatusCode().value()).isEqualTo(502);
        assertThat(res.getHeaders().getFirst("Cache-Control")).isEqualTo("no-store");
    }

    @Test
    void aListWithNoIdentityDoesNotAskTheAgent() throws Exception {
        int before = AGENT.appsCalls.get();
        int rolesBefore = AGENT.meCalls.get();

        ResponseEntity<String> list = get("/api/apps", null);

        assertThat(byId(list, "hello")).isNotNull();
        assertThat(byId(list, "admin")).isNull();
        assertThat(AGENT.appsCalls.get()).isEqualTo(before);
        assertThat(AGENT.meCalls.get()).isEqualTo(rolesBefore);
    }

    private static String me(String... roles) throws Exception {
        return JSON.writeValueAsString(Map.of("id", "person-1", "name", "Person One", "roles", List.of(roles)));
    }

    @Test
    void aProductAppWithRolesIsListedOnlyWhileTheAgentSaysThePersonHoldsOne() throws Exception {
        try {
            AGENT.meBody = me("AUDITOR");
            ResponseEntity<String> auditor = get("/api/apps", "Bearer person-1");
            assertThat(byId(auditor, "admin")).isNotNull();
            assertThat(AGENT.meHeaders.get()).containsEntry("authorization", "Bearer person-1");

            AGENT.meBody = me();
            ResponseEntity<String> other = get("/api/apps", "Bearer person-1");
            assertThat(byId(other, "admin")).as("a role taken away is gone from the next list").isNull();
            assertThat(byId(other, "hello")).isNotNull();

            AGENT.meBody = me("AUDITOR");
            AGENT.meStatus = 401;
            assertThat(byId(get("/api/apps", "Bearer person-1"), "admin")).as("a person the agent cannot name").isNull();
        } finally {
            AGENT.meStatus = 200;
            AGENT.meBody = me();
        }
    }

    @Test
    void onlyTheListIsAnsweredHereAndAWriteUnderTheSamePathIsTheAgents() {
        AGENT.appsBody = "{\"id\":\"notes\"}";
        HttpHeaders headers = new HttpHeaders();
        headers.add("Authorization", "Bearer person-1");
        headers.add("Content-Type", "application/json");

        ResponseEntity<String> created = http.exchange("/api/apps", HttpMethod.POST, new HttpEntity<>("{\"id\":\"notes\"}", headers), String.class);
        ResponseEntity<String> changed = http.exchange("/api/apps/host", HttpMethod.POST, new HttpEntity<>("{}", headers), String.class);

        assertThat(created.getBody()).isEqualTo("{\"id\":\"notes\"}");
        assertThat(changed.getBody()).isEqualTo("{\"id\":\"notes\"}");
        assertThat(AGENT.appsRequestLine.get()).isEqualTo("POST /api/apps/host");
    }
}
