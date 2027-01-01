package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.daquv.quviagent.identity.TestPeople;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.relay.ToolRules;
import com.daquv.quviagent.usage.report.UsagePermissions;

/**
 * invariant — an unsaved page open in the Canvas only reads: a tool that writes, asks first, may reach outside or is the
 * screen's alone never reaches its server, and the reads that do run as the person who made the conversation and give the
 * page nothing the model would not read.
 *
 * Rule: QAP-I17
 */
class CanvasToolCallTest extends QuviDataSessionTestBase {

    @Autowired
    private SessionService service;

    @TempDir
    static Path workspace;

    @DynamicPropertySource
    static void workspace(DynamicPropertyRegistry registry) {
        registry.add("quvi.agent.workspace.dir", workspace::toString);
    }

    private static final String READ = "{\"name\":\"ReadDataEndpoint\",\"arguments\":{\"endpointId\":\"ep-1\"}}";

    private static Map<String, Object> declared(String name, Boolean readOnly, Boolean openWorld) {
        Map<String, Object> def = new LinkedHashMap<>(FakeQuviData.tool(name, null, true,
                FakeQuviData.object(Map.of("endpointId", FakeQuviData.string()), List.of()), null));
        Map<String, Object> hints = new LinkedHashMap<>();
        if (readOnly != null) {
            hints.put("readOnlyHint", readOnly);
        }
        if (openWorld != null) {
            hints.put("openWorldHint", openWorld);
        }
        def.put("annotations", hints);
        return def;
    }

    private static String calls(String session) {
        return "/api/sessions/" + session + "/canvas/tool-calls";
    }

    @Test
    void aReadRunsAsThePersonWhoMadeTheConversationAndNoOneElseCalls() throws Exception {
        String id = sessionWithBob();
        QUVI_DATA.listed = List.of(declared("ReadDataEndpoint", true, false));
        Map<String, Object> rows = Map.of("rows", List.of(List.of("east", 10)));
        QUVI_DATA.answer = call -> with(FakeQuviData.json(rows), rows);

        Reply read = post(calls(id), ADA, READ);

        assertThat(read.status()).isEqualTo(200);
        assertThat(read.body().path("status").asText()).isEqualTo("done");
        assertThat(read.body().path("text").asText()).contains("east");
        assertThat(read.body().path("structured").path("rows").get(0).get(0).asText()).isEqualTo("east");
        assertThat(QUVI_DATA.calls).extracting(Call::token).containsExactly(TestPeople.MINTED + "ada");
        assertThat(QUVI_DATA.calls.get(0).arguments().toString()).isEqualTo("{\"endpointId\":\"ep-1\"}");
        assertThat(jdbc.queryForList("SELECT actor FROM quring_audit_log WHERE verb = 'TOOL_CALL'"
                + " AND target = 'ReadDataEndpoint' AND session_id = ?", String.class, id)).containsExactly("ada");

        QUVI_DATA.calls.clear();
        assertThat(post(calls(id), BOB, READ).body().path("code").asText()).isEqualTo("auth.forbidden");
        assertThat(post(calls(id), EVE, READ).body().path("code").asText()).isEqualTo("session.notFound");
        assertThat(QUVI_DATA.calls).isEmpty();
    }

    @Test
    void onlyAToolDeclaredToReadAndToStayInsideAndShownToTheModelIsCalled() throws Exception {
        String id = sessionWithBob();
        Map<String, Object> screenOnly = FakeQuviData.tool("TablePreview", List.of("app"), true,
                FakeQuviData.object(Map.of(), List.of()), null);
        QUVI_DATA.listed = List.of(declared("Writes", false, false), declared("SaysNothing", null, null),
                declared("ReadsTheWeb", true, true), declared("MayReachOutside", true, null), screenOnly);

        for (String tool : List.of("Writes", "SaysNothing", "ReadsTheWeb", "MayReachOutside", "TablePreview", "Unknown")) {
            Reply reply = post(calls(id), ADA, "{\"name\":\"" + tool + "\",\"arguments\":{}}");
            assertThat(reply.status()).as(tool).isEqualTo(200);
            assertThat(reply.body().path("status").asText()).as(tool).isEqualTo("error");
        }
        assertThat(QUVI_DATA.calls).isEmpty();
        assertThat(post(calls(id), ADA, "{\"name\":\"Writes\",\"arguments\":[1]}").status()).isEqualTo(400);
        assertThat(post(calls(id), ADA, "{}").status()).isEqualTo(400);
    }

    @Test
    void aToolAGroupTurnedOffOrHasAskedAboutFirstIsNotCalled() throws Exception {
        String id = sessionWithBob();
        QUVI_DATA.listed = List.of(declared("ReadDataEndpoint", true, false));
        try {
            for (ToolRules rules : List.of(new ToolRules(Set.of("ReadDataEndpoint"), Set.of()),
                    new ToolRules(Set.of(), Set.of("ReadDataEndpoint")))) {
                service.toolRules((person, universe) -> rules);
                assertThat(post(calls(id), ADA, READ).body().path("status").asText()).as(rules.toString()).isEqualTo("error");
            }
            assertThat(QUVI_DATA.calls).isEmpty();
        } finally {
            // This context is this class's alone (its workspace), so no other class loses its Groups' rules.
            service.toolRules((person, universe) -> ToolRules.NONE);
        }
    }

    @Test
    void theDeploymentsOwnReadAnswersADraftWithinThePersonsPermission() throws Exception {
        String id = sessionWithBob();
        String read = "{\"name\":\"ReadUsage\",\"arguments\":{}}";

        Reply refused = post(calls(id), ADA, read);
        assertThat(refused.body().path("status").asText()).isEqualTo("error");
        assertThat(refused.body().path("text").asText()).contains(UsagePermissions.USAGE_READ);

        TestPermissions.grant(jdbc, "ada", UsagePermissions.USAGE_READ);
        Reply done = post(calls(id), ADA, read);
        assertThat(done.body().path("status").asText()).isEqualTo("done");
        assertThat(done.body().path("structured").path("now").has("codex")).isTrue();
        assertThat(jdbc.queryForList("SELECT actor FROM quring_audit_log WHERE verb = 'TOOL_CALL' AND target = 'ReadUsage'"
                + " AND session_id = ?", String.class, id)).containsExactly("ada", "ada");
        assertThat(QUVI_DATA.calls).isEmpty();
    }

    @Test
    void whatTheServerShowsOnlyToAScreenIsWithheldAndAQuestionIsNotPutToThePerson() throws Exception {
        String id = sessionWithBob();
        QUVI_DATA.listed = List.of(declared("ReadDataEndpoint", true, false));
        QUVI_DATA.answer = call -> with(FakeQuviData.text("2 columns, 40 rows"),
                Map.of("rows", List.of(List.of("shown to the person only"))));

        Reply read = post(calls(id), ADA, READ);

        assertThat(read.body().path("text").asText()).isEqualTo("2 columns, 40 rows");
        assertThat(read.body().toString()).doesNotContain("shown to the person only");

        QUVI_DATA.answer = null;
        QUVI_DATA.refuse = "no such endpoint";
        Reply refused = post(calls(id), ADA, READ);
        assertThat(refused.body().path("status").asText()).isEqualTo("error");
        assertThat(refused.body().path("text").asText()).isEqualTo("no such endpoint");
    }

    private static Map<String, Object> with(Map<String, Object> result, Object structured) {
        Map<String, Object> out = new LinkedHashMap<>(result);
        out.put("structuredContent", structured);
        return out;
    }
}
