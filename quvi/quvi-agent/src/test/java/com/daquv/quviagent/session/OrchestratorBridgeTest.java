package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.ops.GetAgentLogTool;
import com.daquv.quviagent.ops.OperationTools;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelayFace;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.settings.UserSettingService;
import com.daquv.quviagent.store.WorkflowRecords;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — a conversation on an orchestrator that keeps its own record is the same conversation as any other: its turn is written
 * to the conversation's record, and the orchestrator meets tools only through a relay token that stands for that turn and is gone
 * when the turn ends.
 *
 * Rule: AGH-I19, AGH-I30, AGH-I37, AGH-A6, SBS-I2
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example",
        "test.mcp-server.url=http://127.0.0.1:1/mcp", "test.llm.model-type=vllm",
        "test.llm.model=test-model", "quvi.agent.orchestrator.relay-url=https://relay.internal:8443/mcp-relay"})
class OrchestratorBridgeTest {

    @TestConfiguration
    static class Beans {
        @Bean
        @Primary
        OrchestratorAdapters standingAdapters() {
            return new OrchestratorAdapters(List.of(new ScriptedOrchestrator("claude"), new ScriptedOrchestrator("codex")), "claude",
                    a -> true);
        }
    }

    @Autowired
    private SessionService sessions;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private Relay relay;
    @Autowired
    private UserSettingService settings;
    @Autowired
    private SubSessions subSessions;
    @Autowired
    private WorkflowRecords records;
    @Autowired
    private OperationTools operations;

    @BeforeEach
    void ada() {
        ScriptedOrchestrator.reset();
        TestPermissions.clear(jdbc);
        TestPermissions.account(jdbc, "ada");
    }

    // 대화 기록은 이벤트가 나간 뒤에 읽힌다 — 쓰는 쪽이 늦을 수 있어 잠깐 기다린다.
    private int count(String sql, String id) {
        int n = 0;
        for (int i = 0; i < 50 && n == 0; i++) {
            n = jdbc.queryForObject(sql, Integer.class, id);
            if (n == 0) {
                try {
                    Thread.sleep(100);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }
        return n;
    }

    private int status(String token) {
        JsonNode ping = JsonMappers.DEFAULT.createObjectNode().put("jsonrpc", "2.0").put("id", 1).put("method", "ping");
        return new RelayFace(relay).handle("Bearer " + token, ping).status();
    }

    @Test
    void aTurnOfTheOrchestratorIsInTheConversationsRecordAndItsRelayTokenIsGoneWhenItEnds() {
        String id = sessions.create("ada", "Ada", null, null, null, null, null, "claude").id();

        sessions.say(id, "ada", "hello", null);
        assertThat(count("SELECT COUNT(*) FROM quring_workflow WHERE session_id = ?", id))
                .as("the turn is a workflow of the conversation").isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM quring_event WHERE session_id = ? AND event_type = 'message.completed'", id))
                .as("the person's words and the answer are events of the conversation").isEqualTo(2);
        assertThat(ScriptedOrchestrator.TOKENS).as("one token for the turn, handed to the orchestrator before it spoke").hasSize(1);
        assertThat(status(ScriptedOrchestrator.TOKENS.get(0).value())).as("between turns it meets no tool").isEqualTo(503);
    }

    @Test
    void duringTheTurnTheOrchestratorMeetsQuringsOwnToolsThroughTheRelayAsThePersonWhoSpoke() {
        List<String> offered = new ArrayList<>();
        List<String> listed = new ArrayList<>();
        ScriptedOrchestrator.duringTurn = token -> {
            JsonNode list = new RelayFace(relay).handle("Bearer " + token.value(), JsonMappers.DEFAULT.valueToTree(
                    Map.of("jsonrpc", "2.0", "id", 1, "method", "tools/list", "params", Map.of()))).body();
            list.path("result").path("tools").forEach(t -> offered.add(t.path("name").asText()));
            JsonNode call = new RelayFace(relay).handle("Bearer " + token.value(), JsonMappers.DEFAULT.valueToTree(
                    Map.of("jsonrpc", "2.0", "id", 2, "method", "tools/call", "params",
                            Map.of("name", "ListContexts", "arguments", Map.of())))).body();
            listed.add(call.path("result").path("content").get(0).path("text").asText());
        };
        String id = sessions.create("ada", "Ada", null, null, null, null, null, "claude").id();

        sessions.say(id, "ada", "what contexts do I have", null);

        assertThat(offered).as("quring's own tools beside the attached servers'").contains("ListContexts");
        assertThat(offered).as("what the orchestrator brings itself is not offered").doesNotContain("Bash", "WriteFile",
                "SearchWeb", "FetchWeb", "delegate", "UpdatePlan", "AskUserQuestion");
        assertThat(listed).hasSize(1);
        assertThat(listed.get(0)).doesNotContain("TOOL_NOT_AVAILABLE");
    }

    @ParameterizedTest
    @ValueSource(strings = {"claude", "codex"})
    void theOrchestratorGetsQuringsRulesAndTheDateWithTheTurnsTokenAndNotFromTheRelay(String orchestrator) {
        List<JsonNode> initialized = new ArrayList<>();
        ScriptedOrchestrator.duringTurn = token -> initialized.add(new RelayFace(relay).handle("Bearer " + token.value(),
                JsonMappers.DEFAULT.valueToTree(Map.of("jsonrpc", "2.0", "id", 1, "method", "initialize", "params", Map.of())))
                .body().path("result"));
        String id = sessions.create("ada", "Ada", null, null, null, null, null, orchestrator).id();

        sessions.say(id, "ada", "hello", null);

        assertThat(ScriptedOrchestrator.TOKENS).hasSize(1);
        assertThat(ScriptedOrchestrator.TOKENS.get(0).instructions())
                .contains("You are working inside a service").contains("Today's date:").contains("outputs/");
        assertThat(initialized).singleElement().satisfies(r -> assertThat(r.has("instructions")).isFalse());
    }

    @Test
    void anOrchestratorThatCannotTakeTheInstructionsStillGetsThemFromTheRelay() {
        List<String> relayed = new ArrayList<>();
        ScriptedOrchestrator.deafToInstructions = true;
        ScriptedOrchestrator.duringTurn = token -> relayed.add(new RelayFace(relay).handle("Bearer " + token.value(),
                JsonMappers.DEFAULT.valueToTree(Map.of("jsonrpc", "2.0", "id", 1, "method", "initialize", "params", Map.of())))
                .body().path("result").path("instructions").asText());
        String id = sessions.create("ada", "Ada", null, null, null, null, null, "claude").id();

        sessions.say(id, "ada", "hello", null);

        assertThat(relayed).singleElement().satisfies(told -> assertThat(told).contains("You are working inside a service"));
    }

    // incident — 2026-12-25: 턴 셋이 이유 없이 failed 로만 남았다.
    @Test
    void aFailedTurnLeavesItsReasonInTheConversationTheTurnRecordAndTheLog() throws Exception {
        ScriptedOrchestrator.silent = true;
        String id = sessions.create("ada", "Ada", null, null, null, null, null, "claude").id();

        sessions.say(id, "ada", "the words of the question", null);

        assertThat(count("SELECT COUNT(*) FROM quring_workflow WHERE session_id = ? AND failure_category = 'crash'", id)).isEqualTo(1);
        String workflow = jdbc.queryForObject("SELECT workflow_id FROM quring_workflow WHERE session_id = ?", String.class, id);
        assertThat(records.failures(workflow)).singleElement().satisfies(f -> {
            assertThat(f.side()).isEqualTo("orchestrator");
            assertThat(f.source()).isEqualTo("claude");
        });
        ToolHandler logs = operations.handlers("ada", person -> true, ZoneId.of("Asia/Seoul"), () -> 20_000).stream()
                .filter(h -> h.canHandle(GetAgentLogTool.NAME)).findFirst().orElseThrow();
        assertThat(logs.execute(new WorkflowControl("workflow-1", e -> { }), "call-1", GetAgentLogTool.NAME,
                Map.of("sourceName", "agent", "command", "grep 'TURN FAILED' | grep " + workflow)))
                .contains("session=" + id + " user=ada kind=crash cause=claude: no answer").doesNotContain("the words of the question");
    }

    @Test
    void aConversationWhoseHungTurnWasCutGoesOnInASessionOpenedAgain() throws Exception {
        String id = sessions.create("ada", "Ada", null, null, null, null, null, "claude").id();
        sessions.say(id, "ada", "answered", null);
        ScriptedOrchestrator.hangs = true;
        sessions.say(id, "ada", "one", null);
        String workflow = sessions.runningTurn(id).orElseThrow();

        sessions.stopSilentTurns(Duration.ZERO);

        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (sessions.turnRunning(id) && System.nanoTime() < deadline) {
            Thread.sleep(50);
        }
        assertThat(sessions.turnRunning(id)).isFalse();
        assertThat(records.failures(workflow)).singleElement().satisfies(f -> assertThat(f.reason()).isEqualTo("silence"));

        ScriptedOrchestrator.hangs = false;
        sessions.say(id, "ada", "two", null);

        assertThat(ScriptedOrchestrator.OPENED).hasSize(2);
        assertThat(ScriptedOrchestrator.OPENED.get(1).orchestratorSessionId()).as("on the same record").contains("thread-" + id);
        assertThat(ScriptedOrchestrator.SAID).last().asString().endsWith("two");
    }

    @Test
    void everyTurnGetsItsOwnToken() {
        String id = sessions.create("ada", "Ada", null, null, null, null, null, "claude").id();

        sessions.say(id, "ada", "one", null);
        sessions.say(id, "ada", "two", null);

        assertThat(ScriptedOrchestrator.TOKENS).hasSize(2);
        assertThat(ScriptedOrchestrator.TOKENS.get(0).value()).isNotEqualTo(ScriptedOrchestrator.TOKENS.get(1).value());
    }

    @ParameterizedTest
    @ValueSource(strings = {"claude", "codex"})
    void theDefaultChatFindsAndOpensSessionsThroughTheRelayWhicheverOrchestratorRunsIt(String orchestrator) {
        String person = "ada-" + orchestrator;
        TestPermissions.account(jdbc, person);
        settings.save(new PersonKey(person), Map.of(UserSettingService.DEFAULT_CHAT, "on",
                UserSettingService.ORCHESTRATOR, orchestrator));
        String chat = subSessions.ensureDefaultChat(person, "Ada").orElseThrow();
        List<String> offered = new ArrayList<>();
        List<JsonNode> opened = new ArrayList<>();
        ScriptedOrchestrator.duringTurn = token -> {
            // 연 서브 세션의 턴도 이 길로 온다.
            ScriptedOrchestrator.duringTurn = sub -> names(sub.value()).forEach(n -> offered.add("sub:" + n));
            offered.addAll(names(token.value()));
            JsonNode call = new RelayFace(relay).handle("Bearer " + token.value(), JsonMappers.DEFAULT.valueToTree(
                    Map.of("jsonrpc", "2.0", "id", 2, "method", "tools/call", "params", Map.of("name", "EditSessions",
                            "arguments", Map.of("operation", "open", "title", "Sales", "task", "monthly sales", "goal", "a table")))))
                    .body();
            opened.add(call.path("result"));
        };

        sessions.say(chat, person, "take this on", null);

        assertThat(jdbc.queryForObject("SELECT orchestrator_adapter FROM quring_session WHERE session_id = ?", String.class, chat))
                .isEqualTo(orchestrator);
        assertThat(offered).contains("ReadSessions", "EditSessions");
        assertThat(offered).as("a sub-session has neither").anyMatch(n -> n.startsWith("sub:"))
                .doesNotContain("sub:ReadSessions", "sub:EditSessions");
        assertThat(opened).hasSize(1);
        assertThat(opened.get(0).path("isError").asBoolean()).as(opened.get(0).toString()).isFalse();
        assertThat(subSessions.list(chat, person, null, 10).items()).singleElement()
                .satisfies(row -> assertThat(row.title()).isEqualTo("Sales"));
    }

    private List<String> names(String token) {
        List<String> names = new ArrayList<>();
        new RelayFace(relay).handle("Bearer " + token, JsonMappers.DEFAULT.valueToTree(
                Map.of("jsonrpc", "2.0", "id", 1, "method", "tools/list", "params", Map.of()))).body()
                .path("result").path("tools").forEach(t -> names.add(t.path("name").asText()));
        return names;
    }
}
