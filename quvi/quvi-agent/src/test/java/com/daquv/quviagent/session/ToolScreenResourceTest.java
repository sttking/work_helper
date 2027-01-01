package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.identity.TestPeople;
import com.daquv.quviagent.support.JsonMappers;

/**
 * invariant — the screen of a tool reaches the browser only as the data server's own MCP Apps resource: an address some
 * tool of the attached server names in its definition, read on that server with the asking person's own token, kept nowhere.
 * Any other address, a kind that is not a screen, or a person outside the session never gets a body.
 */
class ToolScreenResourceTest extends QuviDataSessionTestBase {

    private static final String SCREEN = "ui://acme-data/orders-view";
    private static final String PAGE = "<!DOCTYPE html><html><body>orders</body></html>";

    @BeforeEach
    void aToolNamesAScreen() {
        List<Map<String, Object>> listed = new ArrayList<>(FakeQuviData.CATALOG);
        Map<String, Object> def = new LinkedHashMap<>(FakeQuviData.tool("OrdersView", List.of("model", "app"), true,
                Map.of("type", "object", "properties", Map.of()), null));
        def.put("_meta", Map.of("ui", Map.of("visibility", List.of("model", "app"), "resourceUri", SCREEN),
                "com.daquv.quvi/role", "orders.view"));
        listed.add(def);
        QUVI_DATA.listed = listed;
        QUVI_DATA.resource = read -> read.uri().equals(SCREEN)
                ? Map.of("contents", List.of(Map.of("uri", SCREEN, "mimeType", "text/html;profile=mcp-app", "text", PAGE)))
                : null;
    }

    private static String screen(String id, String uri) {
        return "/api/sessions/" + id + "/ui-resource?uri=" + URLEncoder.encode(uri, StandardCharsets.UTF_8);
    }

    @Test
    void aScreenSomeToolNamesIsReadAsTheCallerAndKeptNowhere() throws Exception {
        String id = sessionWithBob();
        int texts = jdbc.queryForObject("SELECT COUNT(*) FROM quring_text_store", Integer.class);

        Reply reply = get(screen(id, SCREEN), ADA);

        assertThat(reply.status()).isEqualTo(200);
        assertThat(reply.body().path("uri").asText()).isEqualTo(SCREEN);
        assertThat(reply.body().path("mimeType").asText()).isEqualTo("text/html;profile=mcp-app");
        assertThat(reply.body().path("html").asText()).isEqualTo(PAGE);
        assertThat(QUVI_DATA.reads).extracting(Read::token, Read::uri)
                .containsExactly(tuple(TestPeople.MINTED + "ada", SCREEN));
        assertThat(QUVI_DATA.calls).as("reading a screen runs no tool").isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_text_store", Integer.class)).isEqualTo(texts);
    }

    @Test
    void anAddressNoToolNamesIsNeverReadOnTheServer() throws Exception {
        String id = sessionWithBob();

        Reply other = get(screen(id, "ui://acme-data/not-a-screen-of-any-tool"), ADA);
        Reply skill = get(screen(id, "skill://monthly-close/SKILL.md"), ADA);
        Reply none = get("/api/sessions/" + id + "/ui-resource", ADA);

        assertThat(other.status()).isEqualTo(404);
        assertThat(other.body().path("code").asText()).isEqualTo("data.notFound");
        assertThat(skill.status()).isEqualTo(400);
        assertThat(skill.body().path("code").asText()).isEqualTo("request.invalid");
        assertThat(none.status()).isEqualTo(400);
        assertThat(QUVI_DATA.reads).isEmpty();
    }

    @Test
    void aPersonOutsideTheSessionGetsNoScreen() throws Exception {
        String id = sessionWithBob();

        Reply eves = get(screen(id, SCREEN), EVE);

        assertThat(eves.status()).isEqualTo(404);
        assertThat(eves.body().path("code").asText()).isEqualTo("session.notFound");
        assertThat(QUVI_DATA.reads).isEmpty();
    }

    // incident 2026-12-29 — the screen was drawn from srcdoc, took the console's policy, and ran none of its scripts.
    // Rule: MSF-SC13
    @Test
    void whoeverIsInTheConversationHandsTheScreenToItsFrameAndNobodyElseDoes() throws Exception {
        String at = "/api/sessions/" + sessionWithBob() + "/ui-resource/frame";

        assertThat(handed(at, EVE).statusCode()).isEqualTo(404);
        assertThat(handed(at, null).statusCode()).isEqualTo(401);
        for (String person : List.of(ADA, BOB)) {
            HttpResponse<String> handed = handed(at, person);
            assertThat(handed.statusCode()).as(handed.body()).isEqualTo(200);
            String address = JsonMappers.DEFAULT.readTree(handed.body()).path("path").asText();
            HttpResponse<String> page = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + address)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(page.statusCode()).isEqualTo(200);
            assertThat(page.body()).isEqualTo(PAGE);
        }
    }

    private HttpResponse<String> handed(String at, String person) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + at))
                .header("Content-Type", "text/html;charset=UTF-8").POST(HttpRequest.BodyPublishers.ofString(PAGE));
        if (person != null) {
            request.header("Authorization", person);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void whatIsNotAScreenOrTheServerDoesNotKnowIsNotGivenAsOne() throws Exception {
        String id = sessionWithBob();

        QUVI_DATA.resource = read -> Map.of("contents", List.of(Map.of("uri", SCREEN, "mimeType", "application/json",
                "text", "{}")));
        Reply wrongKind = get(screen(id, SCREEN), ADA);
        QUVI_DATA.resource = null;
        Reply unknown = get(screen(id, SCREEN), ADA);
        QUVI_DATA.resource = read -> Map.of("error", Map.of("code", -32001, "message", "not for you"));
        Reply refused = get(screen(id, SCREEN), ADA);

        assertThat(wrongKind.status()).isEqualTo(502);
        assertThat(wrongKind.body().path("code").asText()).isEqualTo("data.unavailable");
        assertThat(unknown.status()).isEqualTo(404);
        assertThat(unknown.body().path("code").asText()).isEqualTo("data.notFound");
        assertThat(refused.status()).isEqualTo(403);
        assertThat(refused.body().path("code").asText()).isEqualTo("data.refused");
    }

    @Test
    void theAnswerOfAToolThatNamesAScreenSaysWhichScreenDrawsIt() throws Exception {
        String id = sessionWithBob();
        QUVI_DATA.answer = call -> Map.of("content", List.of(Map.of("type", "text", "text", "{\"success\":true,\"data\":{\"rows\":3}}")),
                "isError", false);

        Reply named = post("/api/sessions/" + id + "/screen/OrdersView", ADA, "{\"arguments\":{}}");
        Reply plain = post("/api/sessions/" + id + "/screen/ListTables", ADA, "{\"arguments\":{}}");

        assertThat(named.status()).isEqualTo(200);
        assertThat(named.body().path("result").path("rows").asInt()).isEqualTo(3);
        assertThat(named.body().path("resourceUri").asText()).isEqualTo(SCREEN);
        assertThat(plain.body().has("resourceUri")).isFalse();
    }

    @Test
    void aScreenCallsAToolByTheRoleTheServerMarkedItWith_andTheCallReachesTheServerUnderTheToolsOwnName() throws Exception {
        String id = sessionWithBob();
        QUVI_DATA.answer = call -> Map.of("content", List.of(Map.of("type", "text", "text", "{\"success\":true,\"data\":{}}")),
                "isError", false);

        Reply byRole = post("/api/sessions/" + id + "/screen/orders.view", ADA, "{\"arguments\":{}}");
        Reply byName = post("/api/sessions/" + id + "/screen/OrdersView", ADA, "{\"arguments\":{}}");
        Reply unknown = post("/api/sessions/" + id + "/screen/orders.nothing", ADA, "{\"arguments\":{}}");

        assertThat(byRole.status()).isEqualTo(200);
        assertThat(byName.status()).isEqualTo(200);
        assertThat(byRole.body().path("resourceUri").asText()).isEqualTo(SCREEN);
        assertThat(QUVI_DATA.calls).extracting(Call::tool).containsExactly("OrdersView", "OrdersView");
        assertThat(unknown.status()).isEqualTo(404);
        assertThat(unknown.body().path("code").asText()).isEqualTo("data.notFound");
    }
}
