package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.adapter.CredentialSource;
import com.daquv.quviagent.adapter.McpEntry;
import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.adapter.OrchestratorSession;
import com.daquv.quviagent.adapter.TurnSetup;
import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.Workspace;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.coordination.AgentSweep;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.mcp.HttpMcpClient;
import com.daquv.quviagent.relay.Decision;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.store.OtherInstance;
import com.daquv.quviagent.words.Words;

/**
 * boundary — 두 인스턴스(같은 DB): A 가 돌리던 턴이 쓰기 확인을 기다리다 A 가 죽으면, B 의 스윕(또는 B 가 대화를 이어 여는 것)이 그
 * 턴을 끊긴 턴으로 기록하고, 사람의 다음 메시지로 B 가 이어 열면 마지막 완료 항목부터 이어진다. 도중이던 도구 호출은 "결과 미상"으로
 * 남고 다시 불리지 않는다. 가짜 MCP 서버(실제 HTTP)의 {@code write_rows} 가 그 쓰기 도구다.
 */
@SpringBootTest
class CutOffWorkflowTakeOverTest {

    private static final String OWNER = "owner-1";

    @Autowired
    private ApplicationContext context;
    @Autowired
    private SessionStore storeOfThisInstance;
    @Autowired
    private Relay relay;
    @Autowired
    private AgentSweep sweep;
    @Autowired
    private JdbcTemplate jdbc;

    private FakeMcpServer mcp;
    private final List<OrchestratorSession> sessions = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        mcp = new FakeMcpServer();
        mcp.advertised = List.of("lookup", "write_rows");
    }

    @AfterEach
    void tearDown() {
        sessions.forEach(OrchestratorSession::close);
        mcp.close();
    }

    private static ScriptedLlm llm() {
        return new ScriptedLlm(ScriptedLlm.config(false, null, 1000));
    }

    private OrchestratorSession open(SessionStore store, ScriptedLlm llm, String sessionId,
                                     SessionRestoreTest.EventCollector events) {
        NativeLoopAdapter adapter = new NativeLoopAdapter(llm, NativeLoopSettings.DEFAULT, relay,
                entry -> HttpMcpClient.stateless(entry.address(), entry.token()), Clock.systemUTC(), store);
        OrchestratorSession session = adapter.open(new OpenRequest(sessionId, Optional.empty(),
                TurnSetup.NONE, Workspace.none(), new McpEntry(mcp.address(), () -> "human-token"),
                CredentialSource.none(), SandboxTier.TIER_0, OWNER));
        session.events().subscribe(events);
        sessions.add(session);
        return session;
    }

    private void register(String instanceId, String bootId) {
        jdbc.update("INSERT INTO quring_instance (instance_id, boot_id, started_at, seen_at) "
                + "VALUES (?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)", instanceId, bootId);
    }

    // 그 프로세스의 마지막 heartbeat 가 한도(90초)를 훨씬 넘어 늦었다.
    private void stopHeartbeat(String instanceId, String bootId) {
        jdbc.update("UPDATE quring_instance SET seen_at = ? WHERE instance_id = ? AND boot_id = ?",
                Timestamp.valueOf(LocalDateTime.now().minusMinutes(10)), instanceId, bootId);
    }

    private static String id() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    /** A 가 쓰기 확인을 기다리는 중이던 대화. A 는 이 대화의 턴을 하나 돌리다 멈춘다(죽는 것은 부른 쪽이 정한다). */
    private record Stalled(String sessionId, String workflowId, String confirmationId,
                           OtherInstance.Killable instanceA) {
    }

    private Stalled startWorkflowOnA() throws Exception {
        String conversation = "conv-" + id();
        OtherInstance.Killable a = OtherInstance.named(context, "agent-a-" + id());
        register(a.who().instanceId(), a.who().bootId());
        ScriptedLlm llmA = llm()
                .thenLoad("write_rows")
                .then(req -> LlmResponse.ofToolCalls(List.of(ScriptedLlm.call("w1", "write_rows",
                        Map.of("table", "orders"))), "writing the rows", "raw"))
                .thenText("A never gets this far in the database");
        SessionRestoreTest.EventCollector eventsA = new SessionRestoreTest.EventCollector();
        OrchestratorSession sessionA = open(a, llmA, conversation, eventsA);
        sessionA.say(new UserInput("add the rows"));
        Entry.Confirmation waiting = (Entry.Confirmation) ((OrchestratorEvent.EntryStarted) eventsA.await(
                e -> e instanceof OrchestratorEvent.EntryStarted s && s.entry() instanceof Entry.Confirmation)).entry();
        String workflowId = eventsA.of(OrchestratorEvent.WorkflowStarted.class).get(0).workflowId();
        assertThat(mcp.writes).isEmpty();
        assertThat(mcp.calls).extracting(FakeMcpServer.Call::tool).filteredOn("write_rows"::equals).hasSize(1);
        // A 가 죽는다: 더는 아무것도 쓰지 못하고 heartbeat 도 멈춘다.
        a.kill();
        stopHeartbeat(a.who().instanceId(), a.who().bootId());
        return new Stalled(conversation, workflowId, waiting.id(), a);
    }

    private static List<LlmMessage> lastRequest(ScriptedLlm llm) {
        LlmRequest last = llm.requests.get(llm.requests.size() - 1);
        return last.getMessages();
    }

    private String workflowColumn(String workflowId, String column) {
        return jdbc.queryForObject("SELECT " + column + " FROM quring_workflow WHERE workflow_id = ?", String.class,
                workflowId);
    }

    @Test
    void aSweepByAnotherInstanceRecordsTheCutOffWorkflowAndTheNextMessageContinuesFromTheLastCompletedEntry()
            throws Exception {
        Stalled stalled = startWorkflowOnA();

        assertThat(sweep.runOnce()).as("B 가 스윕 Lease 를 쥐고 돌았다").isTrue();

        assertThat(workflowColumn(stalled.workflowId(), "workflow_status")).isEqualTo("interrupted");
        assertThat(workflowColumn(stalled.workflowId(), "interrupted_reason")).isEqualTo("owner_lost");
        assertThat(jdbc.queryForObject("SELECT status FROM quring_confirmation WHERE confirmation_id = ?",
                String.class, stalled.confirmationId())).as("기다리던 프로세스가 없는 확인은 취소된다")
                .isEqualTo("cancelled");
        // 끊긴 턴의 확인은 더 승인할 수 없다 — 쓰기는 일어나지 않는다.
        assertThat(relay.decide(stalled.confirmationId(), Decision.APPROVE, OWNER).code())
                .isEqualTo("confirmation.expired");

        ScriptedLlm llmB = llm().thenText("Continuing: nothing was written.");
        SessionRestoreTest.EventCollector eventsB = new SessionRestoreTest.EventCollector();
        OrchestratorSession sessionB = open(storeOfThisInstance, llmB, stalled.sessionId(), eventsB);
        sessionB.say(new UserInput("what happened?"));
        eventsB.awaitCompleted(1);

        List<LlmMessage> seen = lastRequest(llmB);
        // 앞의 한 쌍은 write_rows 를 펼친 LoadTools 다.
        assertThat(seen).extracting(LlmMessage::getRole).containsExactly("user", "assistant", "tool", "assistant",
                "tool", "user");
        assertThat(seen.get(0).getContent()).isEqualTo("add the rows");
        assertThat(seen.get(3).getToolCalls()).extracting(c -> c.getId()).containsExactly("w1");
        assertThat(seen.get(4).getToolCallId()).isEqualTo("w1");
        assertThat(seen.get(4).getContent()).contains("RESULT_UNKNOWN").contains("not run again");
        assertThat(seen.get(5).getContent()).isEqualTo("what happened?");

        // 쓰기 도구는 다시 불리지 않았다 — 서버가 받은 write_rows 는 A 의 첫 호출 하나뿐이고 아무것도 쓰이지 않았다.
        assertThat(mcp.calls).extracting(FakeMcpServer.Call::tool).filteredOn("write_rows"::equals).hasSize(1);
        assertThat(mcp.writes).isEmpty();

        // 사람에게 끊김이 보인다: 항목 로그에서 도구 호출은 실패(결과 미상), 확인은 멈춤이고, 새 턴이 알림을 낸다.
        assertThat(jdbc.queryForObject("SELECT node_status FROM quring_node WHERE workflow_id = ? AND source_id = 'w1' "
                + "AND node_name = 'toolCall'", String.class, stalled.workflowId())).isEqualTo("failed");
        assertThat(jdbc.queryForObject("SELECT node_status FROM quring_node WHERE workflow_id = ? AND node_name = "
                + "'confirmation'", String.class, stalled.workflowId())).isEqualTo("cancelled");
        assertThat(eventsB.of(OrchestratorEvent.Notice.class)).anySatisfy(n -> {
            assertThat(n.level()).isEqualTo("warn");
            assertThat(n.message()).as("in the screen language of whoever asked").isEqualTo(Words.in(null, "notice.cutOff"));
        });
    }

    @Test
    void aWorkflowCutOffWhileItsChildWaitsForAConfirmationLeavesEveryOpenEntryClosedAndTheParentContextUntouched()
            throws Exception {
        String conversation = "conv-" + id();
        OtherInstance.Killable a = OtherInstance.named(context, "agent-a-" + id());
        register(a.who().instanceId(), a.who().bootId());
        ScriptedLlm llmA = llm()
                .thenTool("d1", "delegate", Map.of("task", "add the rows"))
                .thenText("A never gets this far in the database");
        llmA.when(r -> r.getSystemPrompt() != null && r.getSystemPrompt().contains("You are a subagent"))
                .thenTool("w1", "write_rows", Map.of("table", "orders"))
                .thenText("child never gets this far");
        SessionRestoreTest.EventCollector eventsA = new SessionRestoreTest.EventCollector();
        OrchestratorSession sessionA = open(a, llmA, conversation, eventsA);
        sessionA.say(new UserInput("add the rows"));
        Entry.Confirmation waiting = (Entry.Confirmation) ((OrchestratorEvent.EntryStarted) eventsA.await(
                e -> e instanceof OrchestratorEvent.EntryStarted s && s.entry() instanceof Entry.Confirmation)).entry();
        String workflowId = eventsA.of(OrchestratorEvent.WorkflowStarted.class).get(0).workflowId();
        a.kill();
        stopHeartbeat(a.who().instanceId(), a.who().bootId());

        assertThat(sweep.runOnce()).isTrue();

        assertThat(relay.decide(waiting.id(), Decision.APPROVE, OWNER).code()).isEqualTo("confirmation.expired");
        assertThat(mcp.writes).isEmpty();

        // 부모의 다음 턴은 부모의 기록에서 이어진다 — 자식의 메시지는 들어 있지 않고, 위임 호출은 결과 미상으로 닫혀 있다.
        ScriptedLlm llmB = llm().thenText("Continuing: nothing was written.");
        SessionRestoreTest.EventCollector eventsB = new SessionRestoreTest.EventCollector();
        OrchestratorSession sessionB = open(storeOfThisInstance, llmB, conversation, eventsB);
        sessionB.say(new UserInput("what happened?"));
        eventsB.awaitCompleted(1);

        // 끊긴 턴의 기록에 돌고 있다고 남은 항목이 없다 — 자식의 task·도구 호출도 위임 호출·확인과 함께 닫혔다.
        assertThat(jdbc.queryForList("SELECT node_name, node_status FROM quring_node WHERE workflow_id = ? "
                + "AND node_status IN ('run', 'running', 'waiting')", workflowId)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT node_status FROM quring_node WHERE workflow_id = ? AND node_name = 'task'",
                String.class, workflowId)).isEqualTo("fail");
        assertThat(jdbc.queryForObject("SELECT node_status FROM quring_node WHERE workflow_id = ? AND source_id = 'd1'",
                String.class, workflowId)).isEqualTo("failed");
        assertThat(jdbc.queryForObject("SELECT node_status FROM quring_node WHERE workflow_id = ? AND source_id = 'w1'",
                String.class, workflowId)).isEqualTo("failed");
        assertThat(jdbc.queryForObject("SELECT node_status FROM quring_node WHERE workflow_id = ? AND node_name = "
                + "'confirmation'", String.class, workflowId)).isEqualTo("cancelled");

        List<LlmMessage> seen = lastRequest(llmB);
        assertThat(seen).extracting(LlmMessage::getRole).containsExactly("user", "assistant", "tool", "user");
        assertThat(seen.get(1).getToolCalls()).extracting(c -> c.getId()).containsExactly("d1");
        assertThat(seen.get(2).getToolCallId()).isEqualTo("d1");
        assertThat(seen.get(2).getContent()).contains("RESULT_UNKNOWN");
        assertThat(mcp.writes).isEmpty();
    }

    @Test
    void openingTheSessionEndsTheOrphanWorkflowEvenBeforeAnySweepRuns() throws Exception {
        Stalled stalled = startWorkflowOnA();

        ScriptedLlm llmB = llm().thenText("ok");
        SessionRestoreTest.EventCollector eventsB = new SessionRestoreTest.EventCollector();
        OrchestratorSession sessionB = open(storeOfThisInstance, llmB, stalled.sessionId(), eventsB);
        sessionB.say(new UserInput("continue"));
        eventsB.awaitCompleted(1);

        assertThat(workflowColumn(stalled.workflowId(), "workflow_status")).isEqualTo("interrupted");
        assertThat(workflowColumn(stalled.workflowId(), "interrupted_reason")).isEqualTo("owner_lost");
        assertThat(lastRequest(llmB)).extracting(LlmMessage::getRole).containsExactly("user", "assistant", "tool",
                "assistant", "tool", "user");
        assertThat(mcp.writes).isEmpty();
    }

    @Test
    void aWorkflowWhoseOwnerIsStillAliveIsNotTakenOver() throws Exception {
        String conversation = "conv-" + id();
        OtherInstance.Killable a = OtherInstance.named(context, "agent-a-" + id());
        register(a.who().instanceId(), a.who().bootId());
        ScriptedLlm llmA = llm()
                .thenLoad("write_rows")
                .then(req -> LlmResponse.ofToolCalls(List.of(ScriptedLlm.call("w1", "write_rows",
                        Map.of("table", "orders"))), null, "raw"))
                .thenText("done");
        SessionRestoreTest.EventCollector eventsA = new SessionRestoreTest.EventCollector();
        OrchestratorSession sessionA = open(a, llmA, conversation, eventsA);
        sessionA.say(new UserInput("add the rows"));
        Entry.Confirmation waiting = (Entry.Confirmation) ((OrchestratorEvent.EntryStarted) eventsA.await(
                e -> e instanceof OrchestratorEvent.EntryStarted s && s.entry() instanceof Entry.Confirmation)).entry();
        String workflowId = eventsA.of(OrchestratorEvent.WorkflowStarted.class).get(0).workflowId();

        sweep.runOnce();
        storeOfThisInstance.open(conversation, null, "nativeloop", OWNER);

        assertThat(workflowColumn(workflowId, "workflow_status")).isEqualTo("running");
        assertThat(relay.decide(waiting.id(), Decision.APPROVE, OWNER).accepted()).isTrue();
        eventsA.awaitCompleted(1);
        assertThat(workflowColumn(workflowId, "workflow_status")).isEqualTo("completed");
        assertThat(mcp.writes).hasSize(1);
    }
}
