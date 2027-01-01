package com.daquv.quviagent.adapter.nativeloop;

import static com.daquv.quviagent.adapter.nativeloop.ScriptedLlm.call;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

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
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.Decision;
import com.daquv.quviagent.relay.DecisionResult;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.relay.TestClock;

/**
 * invariant — 서브에이전트가 낸 쓰기도 부모와 같은 게이트를 지난다: 확인은 대화의 {@code confirmation} entry 으로 올라와 자식의
 * 도구 호출을 보류하고, 소유자의 결정 한 번으로만 실행되거나 막힌다.
 */
class DelegateConfirmationTest {

    private static final String OWNER = "owner-1";

    private FakeMcpServer mcp;
    private OrchestratorSession session;
    private EventLog log;
    private Relay relay;
    private final List<AuditEntry> audit = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        mcp = new FakeMcpServer();
        mcp.advertised = List.of("lookup", "write_rows");
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
        mcp.close();
    }

    private ScriptedLlm openDelegatingAWrite() {
        ScriptedLlm llm = new ScriptedLlm(ScriptedLlm.config(false, null, 1000))
                .thenTool("d1", "delegate", Map.of("task", "add the rows"))
                .then(req -> LlmResponse.ofText("parent saw: " + ScriptedLlm.toolResults(req).get(0), "raw"));
        llm.when(r -> r.getSystemPrompt() != null && r.getSystemPrompt().contains("You are a subagent"))
                .thenTool("w1", "write_rows", Map.of("table", "orders"))
                .then(req -> LlmResponse.ofText("child result: " + ScriptedLlm.toolResults(req).get(0), "raw"));
        relay = new Relay(new RelaySettings(100_000, Duration.ofMinutes(30), Duration.ofHours(1),
                Duration.ofMillis(20)), new TestClock(Instant.parse("2026-12-14T00:00:00Z")), audit::add);
        session = new NativeLoopAdapter(llm, NativeLoopSettings.DEFAULT, relay).open(new OpenRequest("conv-1",
                Optional.empty(), TurnSetup.NONE, Workspace.none(),
                new McpEntry(mcp.address(), () -> "human-token"), CredentialSource.none(), SandboxTier.TIER_0, OWNER));
        log = new EventLog();
        session.events().subscribe(log);
        return llm;
    }

    private Entry.Confirmation waiting() throws InterruptedException {
        return (Entry.Confirmation) ((OrchestratorEvent.EntryStarted) log.await(
                e -> e instanceof OrchestratorEvent.EntryStarted s && s.entry() instanceof Entry.Confirmation)).entry();
    }

    private OrchestratorEvent.WorkflowCompleted finish() throws InterruptedException {
        return (OrchestratorEvent.WorkflowCompleted) log.await(e -> e instanceof OrchestratorEvent.WorkflowCompleted);
    }

    @Test
    void aChildsWriteWaitsAsTheSessionsConfirmationAndRunsOnlyAfterTheOwnerApproves() throws Exception {
        ScriptedLlm llm = openDelegatingAWrite();

        session.say(new UserInput("add the rows"));
        Entry.Confirmation confirmation = waiting();

        // 보류: 확인이 대화 스트림에 올랐고, 서버는 아직 쓰지 않았고, 자식의 task 는 아직 돌고 있다.
        assertThat(confirmation.state()).isEqualTo("waiting");
        assertThat(confirmation.tool()).isEqualTo("write_rows");
        assertThat(mcp.writes).isEmpty();
        assertThat(log.of(OrchestratorEvent.EntryCompleted.class)).extracting(OrchestratorEvent.EntryCompleted::entry)
                .noneMatch(i -> i instanceof Entry.Task);

        // 소유자 아닌 사람의 결정은 받지 않는다 — 자식의 확인도 같은 소유자 검사를 지난다.
        assertThat(relay.decide(confirmation.id(), Decision.APPROVE, "someone-else")).isEqualTo(DecisionResult.NOT_OWNER);
        assertThat(mcp.writes).isEmpty();

        assertThat(relay.decide(confirmation.id(), Decision.APPROVE, OWNER)).isEqualTo(DecisionResult.ACCEPTED);
        assertThat(finish().status()).isEqualTo(WorkflowStatus.COMPLETED);

        assertThat(mcp.writes).containsExactly(Map.of("table", "orders"));
        assertThat(ScriptedLlm.toolResults(llm.requests.get(llm.requests.size() - 1)).get(0))
                .contains("child result: wrote 3 rows");
        assertThat(log.events.stream().map(e -> e instanceof OrchestratorEvent.EntryStarted s ? s.entry()
                        : e instanceof OrchestratorEvent.EntryCompleted c ? c.entry() : null)
                .filter(Entry.Confirmation.class::isInstance).map(Entry.Confirmation.class::cast)
                .map(Entry.Confirmation::state)).containsExactly("waiting", "approved", "done");
        // 같은 사람의 같은 토큰으로 나갔다.
        assertThat(mcp.authorizations).allMatch("Bearer human-token"::equals);
        assertThat(audit).extracting(AuditEntry::action).containsSubsequence(AuditEntry.Action.TOOL_CALL,
                AuditEntry.Action.CONFIRMATION_REQUESTED, AuditEntry.Action.CONFIRMATION_APPROVED,
                AuditEntry.Action.TOOL_RESULT);
    }

    @Test
    void rejectingAChildsWriteNeverRunsItAndTheParentStillGetsAnAnswer() throws Exception {
        openDelegatingAWrite();

        session.say(new UserInput("add the rows"));
        assertThat(relay.decide(waiting().id(), Decision.REJECT, OWNER)).isEqualTo(DecisionResult.ACCEPTED);

        assertThat(finish().status()).isEqualTo(WorkflowStatus.COMPLETED);
        assertThat(mcp.writes).isEmpty();
        assertThat(mcp.declines).isNotEmpty();
    }
}
