package com.daquv.quviagent.adapter.claude;

import com.daquv.quviagent.adapter.TurnSetup;
import com.daquv.quviagent.adapter.OpenRequest;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.CredentialSource;
import com.daquv.quviagent.adapter.Lease;
import com.daquv.quviagent.adapter.LeaseOutcome;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.WorkflowToken;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.support.JsonMappers;

/**
 * boundary — what the adapter asks of its credentials and of the channel, and what it does when the channel goes.
 * Rule: AGH-C12, AGH-C10
 */
class ClaudeAdapterTest {

    private static final Path LEASE_DIR = Path.of("/tmp/claude-lease");

    /** A source that counts what is handed out and given back. */
    private static final class CountingSource implements CredentialSource {
        final List<LeaseOutcome> released = new CopyOnWriteArrayList<>();
        final AtomicInteger acquired = new AtomicInteger();

        @Override
        public Lease acquire(String owner, String sessionId) {
            acquired.incrementAndGet();
            return new ClaudeLease.ConfigDir(LEASE_DIR);
        }

        @Override
        public void release(Lease lease, LeaseOutcome outcome) {
            released.add(outcome);
        }
    }

    private ScenarioRunner opened(CredentialSource source) throws Exception {
        ScenarioRunner run = new ScenarioRunner(source, Map.of("PATH", "/usr/bin"), () -> ScenarioRunner.HUMAN_TOKEN);
        run.run(WireScenarios.read("turn-join").subList(0, 2));
        return run;
    }

    @Test
    void aSourceWithNoClaudeLeaseCannotOpenAClaudeSession() {
        ScenarioRunner run = new ScenarioRunner(CredentialSource.none(), Map.of(), () -> "t");
        assertThatThrownBy(() -> run.adapter.open(run.request(null))).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("임대");
        assertThat(run.launcher.specs).as("nothing was started").isEmpty();
    }

    @Test
    void silenceIsMeasuredOnlyOnASidecarThatTellsItStillHearsClaude() throws Exception {
        ScenarioRunner told = opened(new CountingSource());
        long before = told.session.lastHeardNanos().orElseThrow();
        told.run(List.of(JsonMappers.DEFAULT.readTree("{\"out\":{\"type\":\"active\",\"turnId\":\"t1\"}}")));
        assertThat(told.session.lastHeardNanos().orElseThrow() - before).isPositive();

        ScenarioRunner older = new ScenarioRunner();
        older.run(List.of(WireScenarios.read("turn-join").get(0), JsonMappers.DEFAULT.readTree(
                WireScenarios.read("turn-join").get(1).toString().replace("\"tellsActivity\":true,", ""))));
        assertThat(older.session.lastHeardNanos()).isEmpty();
    }

    @Test
    void theConversationsModelAndEffortStandInForTheDeploymentsSettings() throws Exception {
        ScenarioRunner run = new ScenarioRunner();
        OpenRequest plain = run.request(null);
        OpenRequest chosen = new OpenRequest(plain.sessionId(), plain.orchestratorSessionId(),
                new TurnSetup("model-x", "low", null), plain.workspace(), plain.servers(), plain.credentials(),
                plain.tier(), plain.owner(), plain.universeId(), plain.sessionTools());
        CompletableFuture.supplyAsync(() -> run.adapter.open(chosen));

        String open = run.launcher.awaitStarted().awaitWritten();

        assertThat(open).contains("\"model\":\"model-x\"", "\"effort\":\"low\"");
    }

    @Test
    void aChoiceThatWasDroppedGoesBackToTheDeploymentsModel() throws Exception {
        ScenarioRunner run = opened(new CountingSource());
        run.session.useModel("model-x");
        run.session.useModel(null);
        CompletableFuture.runAsync(() -> run.session.refreshTurnCredentials(new WorkflowToken("qrt1.turn")));

        assertThat(run.process.awaitWritten()).contains("\"model\":\"claude-sonnet-5-5\"");
    }

    @Test
    void theSidecarStartsOnTheLeaseTheSessionIsPinnedTo() throws Exception {
        CountingSource source = new CountingSource();
        ScenarioRunner run = opened(source);
        assertThat(run.launcher.specs.get(0).env()).containsEntry("CLAUDE_CONFIG_DIR", LEASE_DIR.toString())
                .doesNotContainKey("CLAUDE_CODE_OAUTH_TOKEN");
        run.closeSession();
        assertThat(source.released).containsExactly(LeaseOutcome.DONE);
    }

    @Test
    void aLongLivedTokenGoesInAsTheTokenAndNotAsADirectory() throws Exception {
        ScenarioRunner run = new ScenarioRunner(ClaudeCredentials.singleToken("sk-ant-oat-long"), Map.of("PATH", "/usr/bin"),
                () -> "t");
        run.run(WireScenarios.read("turn-join").subList(0, 2));
        assertThat(run.launcher.specs.get(0).env()).containsEntry("CLAUDE_CODE_OAUTH_TOKEN", "sk-ant-oat-long")
                .doesNotContainKey("CLAUDE_CONFIG_DIR");
        assertThat(run.launcher.specs.get(0).toString()).doesNotContain("sk-ant-oat-long");
        assertThat(ClaudeCredentials.singleToken("sk-ant-oat-long").acquire("o", "c").toString()).doesNotContain("sk-ant-oat-long");
    }

    @Test
    void aLimitThatAnotherTryCannotClearGivesTheLeaseBackAsLimitedOnce() throws Exception {
        CountingSource source = new CountingSource();
        ScenarioRunner run = new ScenarioRunner(source, Map.of("PATH", "/usr/bin"), () -> "t");
        run.run(WireScenarios.read("turn-limit-quota"));
        assertThat(source.released).containsExactly(LeaseOutcome.LIMITED);
        run.closeSession();
        assertThat(source.released).as("a lease is given back once").containsExactly(LeaseOutcome.LIMITED);
    }

    @Test
    void aRetryableOutageKeepsTheLease() throws Exception {
        CountingSource source = new CountingSource();
        ScenarioRunner run = new ScenarioRunner(source, Map.of("PATH", "/usr/bin"), () -> "t");
        run.run(WireScenarios.read("turn-limit-overloaded"));
        assertThat(source.released).isEmpty();
    }

    @Test
    void lettingGoOfTheChannelLeavesTheSessionAndTheLeaseWithTheSidecar() throws Exception {
        CountingSource source = new CountingSource();
        ScenarioRunner run = opened(source);
        run.session.detach();
        assertThat(run.process.destroyed()).isTrue();
        assertThat(source.released).isEmpty();
        assertThat(run.process.allWritten()).as("no close was sent").isEmpty();
    }

    @Test
    void aRestingSessionStaysWithTheSidecarAndItsLeaseComesBackOnce() throws Exception {
        CountingSource source = new CountingSource();
        ScenarioRunner run = opened(source);
        run.session.letGo();
        run.session.letGo();
        run.session.close();
        assertThat(run.process.destroyed()).isTrue();
        assertThat(run.process.allWritten()).as("no close was sent").isEmpty();
        assertThat(source.released).hasSize(1);
    }

    @Test
    void whenTheSidecarEndsMidWorkflowTheWorkflowFailsAndTheSessionIsDone() throws Exception {
        ScenarioRunner run = opened(new CountingSource());
        run.process.feed("{\"type\":\"turn.started\",\"turnId\":\"t1\"}");
        run.fed++;
        run.settle();
        assertThat(run.session.runningWorkflowId()).isPresent();
        assertThat(run.session.gone()).isFalse();
        run.process.endOfStream();
        for (int i = 0; i < 200 && run.session.runningWorkflowId().isPresent(); i++) {
            Thread.sleep(10);
        }
        assertThat(run.events.events).last().isInstanceOf(OrchestratorEvent.WorkflowCompleted.class);
        OrchestratorEvent.WorkflowCompleted done = (OrchestratorEvent.WorkflowCompleted) run.events.events.get(run.events.events.size() - 1);
        assertThat(done.status()).isEqualTo(WorkflowStatus.FAILED);
        assertThat(run.session.gone()).as("the next message opens another session").isTrue();
        assertThatThrownBy(() -> run.session.say(new UserInput("again"))).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("끊겼다");
    }

    @Test
    void whenAnotherAgentTakesTheChannelMidWorkflowTheSessionIsDoneAndTheWorkflowHasNotFailed() throws Exception {
        CountingSource source = new CountingSource();
        ScenarioRunner run = opened(source);
        run.process.feed("{\"type\":\"turn.started\",\"turnId\":\"t1\"}");
        run.process.feed("{\"type\":\"detached\",\"reason\":\"replaced\"}");
        run.fed += 2;
        run.settle();
        run.process.endOfStream();

        assertThat(run.session.gone()).as("the next message opens another session").isTrue();
        assertThat(run.session.runningWorkflowId()).as("the turn runs for the other agent").isEmpty();
        assertThatThrownBy(() -> run.session.say(new UserInput("again"))).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("끊겼다");
        run.session.close();
        assertThat(run.process.allWritten()).as("nothing is said into the ended channel").isEmpty();
        assertThat(run.events.events).noneMatch(OrchestratorEvent.WorkflowCompleted.class::isInstance);
        assertThat(source.released).containsExactly(LeaseOutcome.DONE);
    }

    @Test
    void aRequestInFlightWhenTheChannelEndsFailsInsteadOfWaiting() throws Exception {
        ScenarioRunner run = opened(new CountingSource());
        ClaudeSession quick = run.session;
        CompletableFuture<Object> hung = CompletableFuture.supplyAsync(() -> quick.say(new UserInput("hello")));
        run.process.awaitWritten();
        assertThat(hung.isDone()).isFalse();
        run.process.endOfStream();
        assertThatThrownBy(hung::get).hasRootCauseInstanceOf(IllegalStateException.class);
    }

    @Test
    void theSlotThatNamesTheSocketIsAHashAndNotTheSessionId() {
        String slot = ClaudeAdapter.slot("conversation-with-a-long-and-revealing-id");
        assertThat(slot).hasSize(16).matches("[0-9a-f]{16}");
        assertThat(slot).isEqualTo(ClaudeAdapter.slot("conversation-with-a-long-and-revealing-id"))
                .isNotEqualTo(ClaudeAdapter.slot("another"));
        assertThat(JsonMappers.DEFAULT.valueToTree(slot).asText()).doesNotContain("conversation");
    }
}
