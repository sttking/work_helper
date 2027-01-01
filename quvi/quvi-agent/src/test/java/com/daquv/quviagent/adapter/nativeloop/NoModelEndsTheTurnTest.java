package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.CredentialSource;
import com.daquv.quviagent.adapter.McpEntry;
import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.adapter.OrchestratorSession;
import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.TurnSetup;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.Workspace;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.llm.LlmClient;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.relay.TestClock;
import com.daquv.quviagent.runtime.llm.NoModelException;

/**
 * incident — a conversation opened on a deployment with no registered LLM model hung on "working": the turn died in the
 * catch-all with only a log line and no entry for the person. A turn with no model ends with one answer line; any other
 * crash ends it with a failure entry.
 */
class NoModelEndsTheTurnTest {

    private FakeMcpServer mcp;
    private OrchestratorSession session;
    private EventLog log;

    @BeforeEach
    void setUp() throws Exception {
        mcp = new FakeMcpServer();
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
        mcp.close();
    }

    private void open(Supplier<LlmClient> llm, boolean systemAdmin) {
        Relay relay = new Relay(RelaySettings.DEFAULT, new TestClock(Instant.parse("2026-12-19T00:00:00Z")), e -> { });
        session = new NativeLoopAdapter(llm, NativeLoopSettings.DEFAULT, relay, null)
                .withSystemAdmin(person -> systemAdmin)
                .open(new OpenRequest("conv-1", Optional.empty(), TurnSetup.NONE, Workspace.none(),
                        new McpEntry(mcp.address(), () -> "token"), CredentialSource.none(), SandboxTier.TIER_0,
                        "owner-1"));
        log = new EventLog();
        session.events().subscribe(log);
    }

    private OrchestratorEvent.WorkflowCompleted ask(String text) throws InterruptedException {
        session.say(new UserInput(text));
        log.await(e -> !log.of(OrchestratorEvent.WorkflowCompleted.class).isEmpty());
        return log.of(OrchestratorEvent.WorkflowCompleted.class).get(0);
    }

    private List<String> answers() {
        return log.of(OrchestratorEvent.EntryCompleted.class).stream()
                .filter(c -> c.entry() instanceof Entry.AgentMessage)
                .map(c -> ((Entry.AgentMessage) c.entry()).text()).toList();
    }

    private List<Entry.Failure> failures() {
        return log.of(OrchestratorEvent.EntryCompleted.class).stream()
                .map(OrchestratorEvent.EntryCompleted::entry)
                .filter(Entry.Failure.class::isInstance).map(Entry.Failure.class::cast).toList();
    }

    private static Supplier<LlmClient> noModel(boolean notRegistered) {
        return () -> {
            throw new NoModelException("no model", notRegistered);
        };
    }

    @Test
    void aDeploymentWithNoModelAnswersAnAdminWithTheWayToRegisterOne() throws Exception {
        open(noModel(true), true);

        OrchestratorEvent.WorkflowCompleted done = ask("hello");

        assertThat(done.status()).isEqualTo(WorkflowStatus.COMPLETED);
        assertThat(answers()).singleElement().satisfies(a -> assertThat(a).contains("설정 > LLM").contains("등록한 뒤"));
        assertThat(failures()).isEmpty();
    }

    @Test
    void aDeploymentWithNoModelTellsAnyoneElseToAskTheSystemAdmin() throws Exception {
        open(noModel(true), false);

        OrchestratorEvent.WorkflowCompleted done = ask("hello");

        assertThat(done.status()).isEqualTo(WorkflowStatus.COMPLETED);
        assertThat(answers()).singleElement()
                .satisfies(a -> assertThat(a).contains("System Admin 에게").doesNotContain("NoModel"));
    }

    @Test
    void aPersonWhoseGroupClosedEveryModelIsToldToAskAnAdministratorNotToRegister() throws Exception {
        open(noModel(false), true);

        ask("hello");

        assertThat(answers()).singleElement().satisfies(a -> assertThat(a).contains("관리자에게").doesNotContain("등록"));
    }

    @Test
    void aTurnThatCrashesOnAnyOtherErrorEndsFailedWithAFailureEntryAndNoErrorText() throws Exception {
        open(() -> {
            throw new IllegalStateException("provider said: key sk-secret rejected");
        }, true);

        OrchestratorEvent.WorkflowCompleted done = ask("hello");

        assertThat(done.status()).isEqualTo(WorkflowStatus.FAILED);
        assertThat(failures()).singleElement().satisfies(f -> {
            assertThat(f.side()).isEqualTo("turn");
            assertThat(f.continued()).isFalse();
            assertThat(f.source()).isEqualTo(done.workflowId());
        });
        assertThat(done.error()).doesNotContain("sk-secret");
    }

    @Test
    void aTurnThatDiedDoesNotBlockTheNextMessage() throws Exception {
        open(noModel(true), false);
        ask("one");

        session.say(new UserInput("two"));
        log.await(e -> log.of(OrchestratorEvent.WorkflowCompleted.class).size() == 2);

        assertThat(answers()).hasSize(2);
    }
}
