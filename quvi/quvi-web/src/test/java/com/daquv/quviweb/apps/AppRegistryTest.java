package com.daquv.quviweb.apps;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.ResponseEntity;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * invariant — an app's address is the hash of what it contains. The list shows a product app with no condition to everyone
 * and one with roles only to a person holding one of them; a condition of another shape, or a name that is not a built-in
 * role, is refused with the manifest. The list carries the tools an app's manifest declares, and a declaration of another
 * shape is refused; so is a list of Data Endpoint ids of another shape, and none declared is empty.
 *
 * Rule: QAP-C2, QAP-C19
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AppRegistryTest {

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private ObjectMapper json;

    @Test
    void listsHelloWithTheHashItIsServedAt() throws Exception {
        ResponseEntity<String> res = http.getForEntity("/api/apps", String.class);
        JsonNode apps = json.readTree(res.getBody()).path("items");

        JsonNode hello = null;
        for (JsonNode app : apps) {
            if ("hello".equals(app.get("id").asText())) {
                hello = app;
            }
        }
        assertThat(hello).isNotNull();
        assertThat(hello.fieldNames()).toIterable().containsExactlyInAnyOrder("id", "name", "icon", "rail", "bundleHash", "shipped",
                "group", "starred", "pinned", "folderId");
        assertThat(hello.get("shipped").asBoolean()).isTrue();
        assertThat(hello.get("bundleHash").asText()).matches("[0-9a-f]{64}");
        assertThat(http.getForEntity("/apps-run/" + hello.get("bundleHash").asText() + "/index.html", String.class).getStatusCode().value()).isEqualTo(200);
    }

    @Test
    void theSharedKitIsPartOfEachBundle() {
        AppBundle hello = bundle("hello");

        assertThat(hello.files()).containsKeys("index.html", "app.js", "app.css", "manifest.json", "_kit/tokens.css");
    }

    @Autowired
    private AppBundleStore store;

    private AppBundle bundle(String id) {
        return store.all().stream().filter(b -> id.equals(b.manifest().id())).findFirst().orElseThrow();
    }

    @Test
    void theHashFollowsTheContentNotTheOrder() {
        Map<String, byte[]> one = new LinkedHashMap<>();
        one.put("a.js", "1".getBytes(StandardCharsets.UTF_8));
        one.put("b.css", "2".getBytes(StandardCharsets.UTF_8));
        Map<String, byte[]> sameReversed = new LinkedHashMap<>();
        sameReversed.put("b.css", "2".getBytes(StandardCharsets.UTF_8));
        sameReversed.put("a.js", "1".getBytes(StandardCharsets.UTF_8));
        Map<String, byte[]> changed = new LinkedHashMap<>(one);
        changed.put("a.js", "3".getBytes(StandardCharsets.UTF_8));
        Map<String, byte[]> moved = new LinkedHashMap<>();
        moved.put("a.js2", "1".getBytes(StandardCharsets.UTF_8));
        moved.put("b.css", "2".getBytes(StandardCharsets.UTF_8));

        assertThat(AppBundle.hashOf(one)).isEqualTo(AppBundle.hashOf(sameReversed));
        assertThat(AppBundle.hashOf(one)).isNotEqualTo(AppBundle.hashOf(changed)).isNotEqualTo(AppBundle.hashOf(moved));
    }

    @Test
    void anAppWithNoConditionIsEveryonesAndOneWithRolesIsForAPersonHoldingOne() throws Exception {
        AppManifest unconditional = json.readValue("{\"id\":\"a\",\"needs\":null}", AppManifest.class);
        AppManifest absent = json.readValue("{\"id\":\"a\"}", AppManifest.class);
        AppManifest roles = json.readValue("{\"id\":\"a\",\"needs\":{\"anyRole\":[\"AUDITOR\",\"SL_EDITOR\"]}}",
                AppManifest.class);

        assertThat(unconditional.visibility().admits(Set.of())).isTrue();
        assertThat(absent.visibility().admits(null)).isTrue();
        assertThat(roles.visibility().admits(Set.of("SL_EDITOR"))).isTrue();
        assertThat(roles.visibility().admits(Set.of("SYSTEM_ADMIN", "SL_MAINTAINER"))).as("roles are not ranked").isFalse();
        assertThat(roles.visibility().admits(Set.of())).isFalse();
    }

    @Test
    void aProductManifestWithAConditionOfAnotherShapeOrAnUnknownRoleIsRefused() {
        for (String needs : new String[] {"{}", "{\"role\":\"admin\"}", "{\"anyRole\":[]}", "{\"anyRole\":\"AUDITOR\"}",
                "{\"anyRole\":[\"AUDITOR\"],\"universe\":1}", "{\"anyRole\":[\"auditor\"]}", "{\"anyRole\":[\"OWNER\"]}",
                "{\"anyRole\":[1]}", "[]", "\"AUDITOR\"", "true"}) {
            assertThatThrownBy(() -> json.readValue("{\"id\":\"a\",\"needs\":" + needs + "}", AppManifest.class))
                    .as(needs).hasRootCauseInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void aPersonTheConsoleCannotAskAboutSeesOnlyTheProductsAppsOpenToEveryone() throws Exception {
        List<String> ids = new ArrayList<>();
        json.readTree(http.getForEntity("/api/apps", String.class).getBody()).path("items").forEach(app -> ids.add(app.get("id").asText()));

        assertThat(ids).contains("hello").doesNotContain("admin");
    }

    @Test
    void anAppsOriginMustBeABareOrigin() {
        assertThat(new AppsOrigin("").origin()).isEmpty();
        assertThat(new AppsOrigin(" https://apps.example.com:8443/ ").origin()).isEqualTo("https://apps.example.com:8443");
        for (String bad : new String[] {"apps.example.com", "ftp://apps.example.com", "https://apps.example.com/x", "https://u@apps.example.com", "https://apps.example.com?x=1"}) {
            assertThatThrownBy(() -> new AppsOrigin(bad)).as(bad).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void theListCarriesTheToolsAManifestDeclares() throws Exception {
        JsonNode probe = null;
        for (JsonNode app : json.readTree(http.getForEntity("/api/apps", String.class).getBody()).path("items")) {
            if ("_probe".equals(app.get("id").asText())) {
                probe = app;
            }
        }
        assertThat(probe).isNotNull();
        assertThat(probe.get("tools").get("quvi-data").get(0).asText()).isEqualTo("ListTables");
        assertThat(probe.get("tools").get("quvi-data").get(1).asText()).isEqualTo("EditContext");
    }

    @Test
    void aToolDeclarationOfAnotherShapeIsRefused() {
        assertThatThrownBy(() -> AppManifest.declaredTools(Map.of("quvi-data", List.of("X"), "tickets", List.of("X"))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AppManifest.declaredTools(Map.of("bad server", List.of("X"))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AppManifest.declaredTools(Map.of("quvi-data", List.of("a b"))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aDataEndpointListIsReadWhenDeclaredAndRefusedWhenOfAnotherShape() throws Exception {
        AppManifest listed = json.readValue("{\"id\":\"a\",\"dataEndpoints\":[\"endpoint-a1\",\"ep2\"]}", AppManifest.class);
        assertThat(listed.dataEndpoints()).containsExactly("endpoint-a1", "ep2");
        assertThat(json.readValue("{\"id\":\"a\"}", AppManifest.class).dataEndpoints()).isEmpty();
        assertThat(json.readValue("{\"id\":\"a\",\"dataEndpoints\":[]}", AppManifest.class).dataEndpoints()).isEmpty();
        for (String bad : new String[] {"[\"a b\"]", "[\"x\",\"x\"]", "[\"\"]"}) {
            assertThatThrownBy(() -> json.readValue("{\"id\":\"a\",\"dataEndpoints\":" + bad + "}", AppManifest.class))
                    .as(bad).isInstanceOf(Exception.class);
        }
    }
}
