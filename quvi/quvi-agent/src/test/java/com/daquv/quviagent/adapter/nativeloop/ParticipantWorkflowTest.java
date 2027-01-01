package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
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
import com.daquv.quviagent.adapter.SayMode;
import com.daquv.quviagent.adapter.WorkflowBusyException;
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
 * invariant — a workflow works with the permissions of the person who started it, not of the conversation's owner: its tool
 * calls carry that person's token, only that person decides its write confirmation, and another person's message does
 * not join it.
 */
class ParticipantWorkflowTest {

    private static final Instant START = Instant.parse("2026-12-14T00:00:00Z");
    private static final String OWNER = "person:owner";
    private static final String GUEST = "person:guest";

    private FakeMcpServer mcp;
    private OrchestratorSession session;
    private EventLog log;
    private Relay relay;
    private final List<AuditEntry> audit = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        mcp = new FakeMcpServer();
        mcp.advertised = List.of("lookup", "write_rows", "slow");
        relay = new Relay(new RelaySettings(100_000, Duration.ofMinutes(30), Duration.ofHours(1), Duration.ofMillis(20)),
                new TestClock(START), audit::add);
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
        mcp.close();
    }

    private void open(ScriptedLlm llm, McpEntry entry) {
        session = new NativeLoopAdapter(llm, NativeLoopSettings.DEFAULT, relay).open(new OpenRequest("conv-1",
                Optional.empty(), TurnSetup.NONE, Workspace.none(), entry, CredentialSource.none(),
                SandboxTier.TIER_0, OWNER));
        log = new EventLog();
        session.events().subscribe(log);
    }

    private McpEntry entryWithEveryonesToken() {
        return new McpEntry(mcp.address(), () -> "owner-token", person -> person.equals(OWNER) ? "owner-token"
                : "guest-token");
    }

    private static ScriptedLlm llm() {
        return new ScriptedLlm(ScriptedLlm.config(false, null, 1000));
    }

    private Entry.Confirmation waiting() throws InterruptedException {
        return (Entry.Confirmation) ((OrchestratorEvent.EntryStarted) log.await(
                e -> e instanceof OrchestratorEvent.EntryStarted s && s.entry() instanceof Entry.Confirmation)).entry();
    }

    private OrchestratorEvent.WorkflowCompleted finish() throws InterruptedException {
        return (OrchestratorEvent.WorkflowCompleted) log.await(e -> e instanceof OrchestratorEvent.WorkflowCompleted);
    }

    @Test
    void theWorkflowCallsTheToolWithTheSpeakersTokenAndOnlyTheSpeakerDecidesItsWrite() throws Exception {
        open(llm().thenLoad("write_rows").thenTool("w1", "write_rows", Map.of("table", "orders"))
                .then(req -> LlmResponse.ofText("done", "raw")), entryWithEveryonesToken());

        assertThat(session.say(new UserInput("add the rows", GUEST))).isEqualTo(SayMode.STARTED);
        Entry.Confirmation confirmation = waiting();

        // the conversation's owner cannot approve a workflow the guest started; nothing was written
        assertThat(relay.decide(confirmation.id(), Decision.APPROVE, OWNER)).isEqualTo(DecisionResult.NOT_OWNER);
        assertThat(mcp.writes).isEmpty();
        assertThat(relay.decide(confirmation.id(), Decision.APPROVE, GUEST)).isEqualTo(DecisionResult.ACCEPTED);
        assertThat(finish().status()).isEqualTo(WorkflowStatus.COMPLETED);

        assertThat(mcp.writes).containsExactly(Map.of("table", "orders"));
        assertThat(mcp.authorizations).isNotEmpty().allMatch("Bearer guest-token"::equals);
        assertThat(audit).filteredOn(a -> a.action() == AuditEntry.Action.TOOL_CALL
                || a.action() == AuditEntry.Action.CONFIRMATION_REQUESTED
                || a.action() == AuditEntry.Action.CONFIRMATION_APPROVED)
                .extracting(AuditEntry::actor).containsOnly(GUEST);
        assertThat(audit).filteredOn(a -> a.action() == AuditEntry.Action.CONFIRMATION_DENIED)
                .extracting(AuditEntry::actor).containsExactly(OWNER);
    }

    @Test
    void eachWorkflowUsesItsOwnStarterEvenWhenTheOwnerAndTheGuestTakeWorkflows() throws Exception {
        open(llm().thenLoad("lookup").thenTool("c1", "lookup", Map.of("q", "a")).thenText("one")
                .thenLoad("lookup").thenTool("c2", "lookup", Map.of("q", "b")).thenText("two")
                .thenLoad("lookup").thenTool("c3", "lookup", Map.of("q", "c")).thenText("three"),
                entryWithEveryonesToken());

        for (String speaker : new String[] {OWNER, GUEST, OWNER}) {
            int before = log.of(OrchestratorEvent.WorkflowCompleted.class).size();
            session.say(new UserInput("look it up", speaker));
            long deadline = System.nanoTime() + 20_000_000_000L;
            while (log.of(OrchestratorEvent.WorkflowCompleted.class).size() == before && System.nanoTime() < deadline) {
                Thread.sleep(10);
            }
        }

        // the requests of each workflow carry that workflow's person only: owner, guest, owner — no token crosses over
        List<String> runs = new ArrayList<>();
        for (String auth : mcp.authorizations) {
            if (runs.isEmpty() || !runs.get(runs.size() - 1).equals(auth)) {
                runs.add(auth);
            }
        }
        assertThat(runs).containsExactly("Bearer owner-token", "Bearer guest-token", "Bearer owner-token");
    }

    @Test
    void anotherPersonsMessageDoesNotJoinARunningWorkflowButTheStartersOwnDoes() throws Exception {
        open(llm().thenLoad("write_rows").thenTool("w1", "write_rows", Map.of("table", "orders"))
                .then(req -> LlmResponse.ofText("done", "raw")), entryWithEveryonesToken());
        session.say(new UserInput("add the rows", GUEST));
        Entry.Confirmation confirmation = waiting();

        assertThat(session.runningInitiator()).contains(GUEST);
        assertThatThrownBy(() -> session.say(new UserInput("also drop it", OWNER))).isInstanceOf(WorkflowBusyException.class);
        assertThat(session.say(new UserInput("and the totals", GUEST))).isEqualTo(SayMode.JOINED);

        relay.decide(confirmation.id(), Decision.REJECT, GUEST);
        assertThat(finish().status()).isEqualTo(WorkflowStatus.COMPLETED);
        // the refused message left nothing in the conversation
        assertThat(log.of(OrchestratorEvent.EntryCompleted.class)).extracting(OrchestratorEvent.EntryCompleted::entry)
                .noneMatch(i -> i instanceof Entry.UserMessage u && u.text().equals("also drop it"));
    }

    @Test
    void withoutAWayToReadTheirTokenAnotherPersonsWorkflowDoesNotRunOnTheOwnersToken() throws Exception {
        open(llm().then(req -> LlmResponse.ofText("never", "raw")),
                new McpEntry(mcp.address(), () -> "owner-token"));

        assertThatThrownBy(() -> session.say(new UserInput("hello", GUEST))).isInstanceOf(IllegalStateException.class);
        assertThat(mcp.authorizations).isEmpty();
        assertThat(session.runningInitiator()).isEmpty();
        // the owner's own workflow is unchanged
        assertThat(session.say(new UserInput("hello"))).isEqualTo(SayMode.STARTED);
        assertThat(finish().status()).isEqualTo(WorkflowStatus.COMPLETED);
        assertThat(mcp.authorizations).allMatch("Bearer owner-token"::equals);
    }
}
