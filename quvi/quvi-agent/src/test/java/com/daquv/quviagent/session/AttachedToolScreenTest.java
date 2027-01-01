package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;

import com.daquv.quviagent.mcpregistry.McpServerPermissions;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.toolscreen.ToolResultStore;
import com.daquv.quviagent.toolscreen.ToolScreens;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — the result kept for a Tool Screen goes only to the person who started the turn, with the screen attached now and
 * without calling the tool again: anybody else is told there is none, and so is that person once the screen is taken off. The
 * result is deleted when that person deletes the conversation and one over 1 MB is never kept. Attaching, taking off and
 * restoring need the permission to register MCP Servers; the last 20 versions are kept with who, when and why, and each change
 * leaves an Audit Log line without the HTML.
 *
 * Rule: TSC-I2, TSC-I3, TSC-I5, TSC-I6, TSC-I7
 */
class AttachedToolScreenTest extends QuviDataSessionTestBase {

    private static final String SERVER = "quvi-data";
    private static final String TOOL = "ListOrders";
    private static final String CALL = "call-1";
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    @LocalServerPort
    private int port;

    @Autowired
    private ToolScreens screens;
    @Autowired
    private ToolResultStore results;

    @BeforeEach
    void aToolToDraw() {
        clean();
        TestPermissions.grant(jdbc, "ada", McpServerPermissions.MCP_SERVER_REGISTER);
        offer(Map.of("type", "object", "properties", Map.of("orders", Map.of("type", "array"))));
    }

    // 같은 context 를 쓰는 다른 시험에 줄을 남기지 않는다.
    @AfterEach
    void clean() {
        for (String table : List.of("quring_tool_result", "quring_tool_screen_version", "quring_tool_screen")) {
            jdbc.update("DELETE FROM " + table);
        }
    }

    private static void offer(Map<String, Object> outputSchema) {
        List<Map<String, Object>> listed = new ArrayList<>(FakeQuviData.CATALOG);
        Map<String, Object> def = new LinkedHashMap<>(FakeQuviData.tool(TOOL, List.of("model"), true,
                Map.of("type", "object", "properties", Map.of()), outputSchema));
        listed.add(def);
        QUVI_DATA.listed = listed;
    }

    private long attach(String html, String reason) {
        return screens.attach("ada", screens.check("ada", SERVER, TOOL, html.getBytes(StandardCharsets.UTF_8), null), reason);
    }

    private boolean keep(String session, String workflow, String person, String text) {
        JsonNode content = JsonMappers.DEFAULT.valueToTree(List.of(Map.of("type", "text", "text", text),
                Map.of("type", "image", "mimeType", "image/png", "data", "AAAA")));
        return results.keep(new ToolResultStore.Call(session, workflow, CALL, person, SERVER, TOOL), Map.of("region", "west"),
                content, JsonMappers.DEFAULT.valueToTree(Map.of("orders", List.of(1, 2))));
    }

    private static String screenOf(String session, String workflow) {
        return "/api/sessions/" + session + "/workflows/" + workflow + "/nodes/" + CALL + "/tool-screen";
    }

    @Test
    void thePersonWhoStartedTheTurnGetsTheResultWithTheScreenAndTheToolIsNotCalled() throws Exception {
        String id = sessionWithBob();
        String workflow = answeredBy(id, ADA);
        attach("<p>one</p>", "first");
        assertThat(keep(id, workflow, "ada", "2 orders")).isTrue();
        QUVI_DATA.calls.clear();

        Reply reply = get(screenOf(id, workflow), ADA);
        Reply head = get(screenOf(id, workflow) + "?head=true", ADA);

        assertThat(reply.status()).isEqualTo(200);
        assertThat(reply.body().path("html").asText()).isEqualTo("<p>one</p>");
        assertThat(reply.body().path("input").path("region").asText()).isEqualTo("west");
        assertThat(reply.body().path("content").get(0).path("text").asText()).isEqualTo("2 orders");
        assertThat(reply.body().path("content").get(1).has("data")).as("no bytes go to the text store").isFalse();
        assertThat(reply.body().path("structuredContent").path("orders")).hasSize(2);
        assertThat(head.body().path("tool").asText()).isEqualTo(TOOL);
        assertThat(head.body().has("html") || head.body().has("content")).isFalse();
        assertThat(QUVI_DATA.calls).as("the tool is not called again").isEmpty();
    }

    @Test
    void anybodyElseIsToldThereIsNoneByTheDirectAddressToo() throws Exception {
        String id = sessionWithBob();
        String workflow = answeredBy(id, ADA);
        attach("<p>one</p>", "first");
        keep(id, workflow, "ada", "2 orders");
        post("/api/sessions/" + id + "/workflows/" + workflow + "/share", ADA);

        Reply bobs = get(screenOf(id, workflow), BOB);
        Reply none = get(screenOf(id, "no-such-turn"), BOB);
        Reply eves = get(screenOf(id, workflow), EVE);

        assertThat(bobs.status()).isEqualTo(404);
        assertThat(bobs.body()).as("the same answer as a turn that is not there").isEqualTo(none.body());
        assertThat(eves.body().path("code").asText()).isEqualTo("session.notFound");
        assertThat(post(screenOf(id, workflow) + "/failure", BOB, "{\"version\":1}").status()).isEqualTo(404);
        assertThat(postHtml(screenOf(id, workflow) + "/frame", BOB, "<p>one</p>").status()).isEqualTo(404);
        assertThat(screens.list("ada").get(0).failedAt()).isNull();
    }

    @Test
    void thePageIsOpenedOnceFromAnAddressWhosePolicyLeavesItNoNetworkAndNoOrigin() throws Exception {
        String id = sessionWithBob();
        String workflow = answeredBy(id, ADA);
        attach("<p>one</p>", "first");
        keep(id, workflow, "ada", "2 orders");

        String path = postHtml(screenOf(id, workflow) + "/frame", ADA, "<p>drawn</p>").body().path("path").asText();
        HttpResponse<String> page = open(path);

        assertThat(page.body()).isEqualTo("<p>drawn</p>");
        assertThat(page.headers().firstValue("Content-Security-Policy").orElseThrow())
                .contains("sandbox allow-scripts", "default-src 'none'", "connect-src 'none'");
        assertThat(open(path).statusCode()).as("the address opens once").isEqualTo(404);
    }

    private Reply postHtml(String path, String auth, String body) throws Exception {
        HttpResponse<String> response = HTTP.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Content-Type", "text/html;charset=UTF-8").header("Authorization", auth)
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
        return new Reply(response.statusCode(), JsonMappers.DEFAULT.readTree(response.body()));
    }

    private HttpResponse<String> open(String path) throws Exception {
        return HTTP.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void aCardsPreviewIsDrawnWithItsOwnPageForThatPersonOnlyAndIsGoneWithTheCard() throws Exception {
        String id = sessionWithBob();
        String workflow = answeredBy(id, ADA);
        attach("<p>one</p>", "first");
        ToolScreens.Checked checked = screens.check("ada", SERVER, TOOL, "<p>new</p>".getBytes(StandardCharsets.UTF_8), null);
        ToolScreens.Sample sample = ToolScreens.sample(SERVER, TOOL,
                "{\"content\":[],\"structuredContent\":{\"orders\":[7]}}".getBytes(StandardCharsets.UTF_8));

        assertThat(screens.keepPreview(id, workflow, "preview-1", "ada", checked, sample)).isTrue();
        String path = screenOf(id, workflow).replace(CALL, "preview-1");
        Reply reply = get(path, ADA);

        assertThat(reply.body().path("html").asText()).isEqualTo("<p>new</p>");
        assertThat(reply.body().path("structuredContent").path("orders").get(0).asInt()).isEqualTo(7);
        assertThat(get(path, BOB).status()).isEqualTo(404);
        post(path + "/failure", ADA, "{\"version\":1}");
        assertThat(screens.list("ada").get(0).state()).as("a page nobody uses yet marks nothing").isEqualTo("ok");

        screens.dropPreview(workflow, "preview-1");
        assertThat(get(path, ADA).status()).isEqualTo(404);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_text_store WHERE entity_type = 'tool_result'",
                Integer.class)).isZero();
    }

    @Test
    void onlyToolsThatSayTheyReadAndHaveNoScreenAreSuggested() {
        assertThat(screens.candidates("ada", SERVER, null)).extracting(ToolScreens.Candidate::tool).contains(TOOL)
                .doesNotHaveDuplicates();
        assertThat(screens.candidates("ada", "nowhere", null)).isNull();
        QUVI_DATA.listed = List.of(FakeQuviData.tool(TOOL, List.of("model"), false, Map.of("type", "object"), null));
        assertThat(screens.candidates("ada", SERVER, null)).as("one that writes").isEmpty();
    }

    @Test
    void anOldTurnIsDrawnWithTheScreenAttachedNowAndWithNoneOnceItIsTakenOff() throws Exception {
        String id = sessionWithBob();
        String workflow = answeredBy(id, ADA);
        attach("<p>one</p>", "first");
        keep(id, workflow, "ada", "2 orders");

        attach("<p>two</p>", "bigger numbers");
        assertThat(get(screenOf(id, workflow), ADA).body().path("html").asText()).isEqualTo("<p>two</p>");

        screens.remove("ada", SERVER, TOOL, "not used");
        assertThat(get(screenOf(id, workflow), ADA).status()).isEqualTo(404);
        assertThat(screens.list("ada").get(0).state()).isEqualTo("removed");

        long restored = screens.restore("ada", SERVER, TOOL, 1, "back to the first");
        assertThat(get(screenOf(id, workflow), ADA).body().path("html").asText()).isEqualTo("<p>one</p>");
        assertThat(restored).as("a restore is a new change").isEqualTo(4);
        assertThat(screens.detail("ada", SERVER, TOOL).versions())
                .extracting(v -> v.version() + " " + v.change() + " " + v.changedBy() + " " + v.reason() + " " + v.restorable())
                .containsExactly("4 restore ada back to the first true", "3 delete ada not used false",
                        "2 set ada bigger numbers true", "1 set ada first true");
        assertThat(jdbc.queryForList("SELECT reason FROM quring_audit_log WHERE verb = 'TOOL_SCREEN_CHANGED'"
                + " AND target = 'tool-screen:quvi-data:ListOrders'", String.class))
                .containsExactlyInAnyOrder("attach", "edit", "remove", "restore");
    }

    @Test
    void aFailureIsWrittenOnTheVersionThatFailedOnlyAndANewVersionClearsIt() throws Exception {
        String id = sessionWithBob();
        String workflow = answeredBy(id, ADA);
        attach("<p>one</p>", "first");
        keep(id, workflow, "ada", "2 orders");
        assertThat(screens.list("ada").get(0).state()).isEqualTo("ok");

        assertThat(post(screenOf(id, workflow) + "/failure", ADA, "{\"version\":1}").status()).isEqualTo(204);
        assertThat(screens.list("ada").get(0).state()).isEqualTo("failed");
        assertThat(screens.list("ada").get(0).failedAt()).isNotNull();

        attach("<p>two</p>", "fixed");
        post(screenOf(id, workflow) + "/failure", ADA, "{\"version\":1}");
        assertThat(screens.list("ada").get(0).state()).isEqualTo("ok");
        assertThat(post(screenOf(id, workflow) + "/failure", ADA, "{}").status()).isEqualTo(400);
    }

    @Test
    void aToolWhoseOutputSchemaChangedSinceIsMarkedAndStillDrawn() {
        attach("<p>one</p>", "first");

        offer(Map.of("type", "object", "properties", Map.of("lines", Map.of("type", "array"))));

        assertThat(screens.list("ada")).singleElement().satisfies(s -> assertThat(s.state()).isEqualTo("check"));
        assertThat(screens.detail("ada", SERVER, TOOL).html()).isEqualTo("<p>one</p>");
    }

    @Test
    void deletingTheConversationDeletesThatPersonsResults() throws Exception {
        String id = sessionWithBob();
        String workflow = answeredBy(id, ADA);
        keep(id, workflow, "ada", "adas");
        keep(id, "bobs-turn", "bob", "bobs");

        assertThat(post("/api/sessions/" + id + "/delete", ADA).status()).isLessThan(300);

        assertThat(jdbc.queryForList("SELECT user_id FROM quring_tool_result", String.class)).containsExactly("bob");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_text_store WHERE entity_type = 'tool_result'"
                + " AND content LIKE '%adas%'", Integer.class)).isZero();
        assertThat(keep(id, workflow, "ada", "late")).as("a turn still running leaves nothing behind").isFalse();
    }

    @Test
    void aResultOverOneMegabyteIsNotKept() throws Exception {
        String id = sessionWithBob();

        assertThat(keep(id, "w-1", "ada", "a".repeat(ToolResultStore.MAX_BYTES))).isFalse();
        assertThat(keep(id, "w-1", "ada", "a".repeat(ToolResultStore.MAX_BYTES - 1000))).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_tool_result", Integer.class)).isEqualTo(1);
    }

    @Test
    void onlyTheLastTwentyVersionsAreKept() {
        for (int i = 1; i <= 23; i++) {
            attach("<p>" + i + "</p>", "change " + i);
        }

        assertThat(screens.detail("ada", SERVER, TOOL).versions()).hasSize(20)
                .extracting(ToolScreens.Version::version).startsWith(23L).endsWith(4L);
        assertThat(jdbc.queryForObject("SELECT COUNT(DISTINCT entity_id) FROM quring_text_store"
                + " WHERE entity_type = 'tool_screen'", Integer.class)).isEqualTo(20);
        assertThatThrownBy(() -> screens.restore("ada", SERVER, TOOL, 3, "too old"))
                .isInstanceOf(ToolScreens.Refused.class).hasMessageContaining("no version 3");
    }

    @Test
    void aToolTheServerDoesNotHaveAndAPersonWithoutThePermissionAreRefused() {
        byte[] page = "<p>one</p>".getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> screens.check("ada", SERVER, "ListOrder", page, null))
                .isInstanceOf(ToolScreens.Refused.class).hasMessageContaining("ListOrders");
        assertThatThrownBy(() -> screens.check("ada", "nowhere", TOOL, page, null))
                .isInstanceOf(ToolScreens.Refused.class).hasMessageContaining("nowhere");
        assertThat(screens.mayEdit("bob")).isFalse();
        assertThatThrownBy(() -> screens.list("bob")).isInstanceOfSatisfying(ToolScreens.Refused.class,
                e -> assertThat(e.forbidden()).isTrue());
        assertThatThrownBy(() -> screens.check("bob", SERVER, TOOL, page, null))
                .isInstanceOfSatisfying(ToolScreens.Refused.class, e -> assertThat(e.forbidden()).isTrue());
    }
}
