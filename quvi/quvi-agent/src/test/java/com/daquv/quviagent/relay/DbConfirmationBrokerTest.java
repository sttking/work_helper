package com.daquv.quviagent.relay;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.store.ConfirmationTexts;

/**
 * boundary — 확인 대기는 DB 에 있다: 기다리는 프로세스와 결정을 누르는 프로세스가 달라도 한 번만 결정되고, 만료는 DB 시각이 정하며,
 * 턴이 더는 돌지 않으면 결정을 받지 않는다. 확인 줄에는 글이 없다.
 */
@SpringBootTest
class DbConfirmationBrokerTest {

    private static final String OWNER = "owner-1";

    @Autowired
    private QuringConfirmationRepository repository;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private AgentInstance self;
    @Autowired
    private ConfirmationTexts texts;

    private final ExecutorService pool = Executors.newCachedThreadPool();

    @AfterEach
    void shutdown() {
        pool.shutdownNow();
    }

    private ConfirmationBroker process(Duration ttl) {
        RelaySettings settings = new RelaySettings(100_000, ttl, Duration.ofHours(1), Duration.ofMillis(20));
        return new DbConfirmationBroker(repository, transactionManager, Clock.systemUTC(), settings, AuditLog.none(), texts);
    }

    private static final class Workflow implements GateWorkflow {
        final String id = "turn-" + UUID.randomUUID().toString().substring(0, 8);
        final List<OrchestratorEvent> events = new CopyOnWriteArrayList<>();
        final AtomicBoolean cancelled = new AtomicBoolean();

        @Override
        public String workflowId() {
            return id;
        }

        @Override
        public boolean isCancelled() {
            return cancelled.get();
        }

        @Override
        public void emit(OrchestratorEvent event) {
            events.add(event);
        }

        @Override
        public String modelNote(String toolCallId) {
            return null;
        }

        List<String> confirmationStates() {
            return events.stream().map(e -> e instanceof OrchestratorEvent.EntryStarted s ? s.entry()
                            : e instanceof OrchestratorEvent.EntryCompleted c ? c.entry() : null)
                    .filter(Entry.Confirmation.class::isInstance).map(Entry.Confirmation.class::cast)
                    .map(Entry.Confirmation::state).toList();
        }

        String waitingId() throws InterruptedException {
            long deadline = System.nanoTime() + 10_000_000_000L;
            while (System.nanoTime() < deadline) {
                for (OrchestratorEvent e : events) {
                    if (e instanceof OrchestratorEvent.EntryStarted s && s.entry() instanceof Entry.Confirmation c) {
                        return c.id();
                    }
                }
                Thread.sleep(5);
            }
            throw new AssertionError("no confirmation was put up");
        }
    }

    private Workflow runningWorkflow() {
        Workflow workflow = new Workflow();
        jdbc.update("INSERT INTO quring_workflow (workflow_id, session_id, workflow_seq, workflow_type, "
                + "workflow_status, workflow_start, owner_instance, owner_boot_id) VALUES (?, ?, 1, 'AGENT', 'running', "
                + "CURRENT_TIMESTAMP, ?, ?)",
                workflow.id, "conv-" + workflow.id, self.instanceId(), self.bootId());
        return workflow;
    }

    private Future<ConfirmationBroker.Ended> await(ConfirmationBroker broker, Workflow workflow) {
        return pool.submit(() -> broker.await(workflow, "conv-" + workflow.id, OWNER, "write_rows",
                List.of("Insert 3 rows into orders", "Affects table: orders"), List.of()));
    }

    @Test
    void twoInstancesPressingTheSameConfirmationAtOnceDecideItExactlyOnce() throws Exception {
        ConfirmationBroker waiting = process(Duration.ofMinutes(30));
        ConfirmationBroker other = process(Duration.ofMinutes(30));
        Workflow workflow = runningWorkflow();
        Future<ConfirmationBroker.Ended> ended = await(waiting, workflow);
        String id = workflow.waitingId();

        int pressers = 8;
        CountDownLatch go = new CountDownLatch(1);
        List<CompletableFuture<DecisionResult>> results = new ArrayList<>();
        for (int i = 0; i < pressers; i++) {
            // 절반은 기다리는 프로세스에서, 절반은 다른 프로세스에서, 승인과 거절을 섞어 누른다.
            ConfirmationBroker door = i % 2 == 0 ? waiting : other;
            Decision decision = i % 3 == 0 ? Decision.REJECT : Decision.APPROVE;
            results.add(CompletableFuture.supplyAsync(() -> {
                try {
                    go.await();
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
                return door.decide(id, decision, OWNER);
            }, pool));
        }
        go.countDown();
        List<DecisionResult> all = results.stream().map(CompletableFuture::join).toList();

        assertThat(all).filteredOn(DecisionResult::accepted).as("한 번만 적용된다").hasSize(1);
        assertThat(all).filteredOn(r -> !r.accepted()).extracting(DecisionResult::code)
                .containsOnly("confirmation.used");
        ConfirmationBroker.Ended result = ended.get();
        assertThat(result.outcome()).isIn(ConfirmationBroker.Outcome.APPROVED, ConfirmationBroker.Outcome.REJECTED);
        String stored = jdbc.queryForObject("SELECT status FROM quring_confirmation WHERE confirmation_id = ?",
                String.class, id);
        assertThat(stored).isEqualTo(result.outcome() == ConfirmationBroker.Outcome.APPROVED ? "approved" : "rejected");
        assertThat(jdbc.queryForObject("SELECT decided_by FROM quring_confirmation WHERE confirmation_id = ?",
                String.class, id)).isEqualTo(OWNER);
    }

    @Test
    void aDecisionPressedOnAnotherInstanceWakesTheOneWaiting() throws Exception {
        ConfirmationBroker waiting = process(Duration.ofMinutes(30));
        ConfirmationBroker other = process(Duration.ofMinutes(30));
        Workflow workflow = runningWorkflow();
        Future<ConfirmationBroker.Ended> ended = await(waiting, workflow);
        String id = workflow.waitingId();

        assertThat(other.decide(id, Decision.APPROVE, OWNER).accepted()).isTrue();

        assertThat(ended.get().outcome()).isEqualTo(ConfirmationBroker.Outcome.APPROVED);
        waiting.done(workflow, "write_rows", id, List.of("s"), List.of(), ended.get().expiresAt());
        assertThat(workflow.confirmationStates()).containsExactly("waiting", "approved", "done");
        assertThat(jdbc.queryForObject("SELECT status FROM quring_confirmation WHERE confirmation_id = ?",
                String.class, id)).isEqualTo("done");
    }

    private Future<ConfirmationBroker.Ended> awaitWithSecretField(ConfirmationBroker broker, Workflow workflow) {
        return pool.submit(() -> broker.await(workflow, "conv-" + workflow.id, OWNER, "EditSettings",
                new ConfirmCard(List.of("Change a provider"), List.of(ConfirmCard.Change.of("credentials",
                        "Credentials", CardValue.none(), CardValue.word("typedOnCard"))), null, List.of("apiKey")), List.of()));
    }

    @Test
    void aSecretTypedOnTheCardReachesTheWaitingThreadInMemoryAndIsNeverStored() throws Exception {
        ConfirmationBroker waiting = process(Duration.ofMinutes(30));
        Workflow workflow = runningWorkflow();
        Future<ConfirmationBroker.Ended> ended = awaitWithSecretField(waiting, workflow);
        String id = workflow.waitingId();

        // an approval without the card's secret input filled is not taken, and the card keeps waiting
        assertThat(waiting.decide(id, Decision.APPROVE, OWNER, CardSecrets.NONE).code())
                .isEqualTo("confirmation.secretsMissing");
        assertThat(jdbc.queryForObject("SELECT status FROM quring_confirmation WHERE confirmation_id = ?",
                String.class, id)).isEqualTo("waiting");

        assertThat(waiting.decide(id, Decision.APPROVE, OWNER, new CardSecrets(java.util.Map.of("apiKey", "sk-typed-1")))
                .accepted()).isTrue();

        ConfirmationBroker.Ended result = ended.get();
        assertThat(result.secrets().get("apiKey")).isEqualTo("sk-typed-1");
        assertThat(jdbc.queryForList("SELECT tool, status FROM quring_confirmation").toString())
                .doesNotContain("sk-typed-1");
        assertThat(workflow.events.toString()).doesNotContain("sk-typed-1");
        // the entry the screens read names the input and carries no value
        Entry.Confirmation entry = workflow.events.stream().filter(e -> e instanceof OrchestratorEvent.EntryStarted)
                .map(e -> (Entry.Confirmation) ((OrchestratorEvent.EntryStarted) e).entry()).findFirst().orElseThrow();
        assertThat(entry.secretFields()).containsExactly("apiKey");
        assertThat(entry.changes()).hasSize(1);
    }

    @Test
    void aSecretPressedOnAnotherInstanceIsNotTakenSoItIsNeverCarriedThroughTheDatabase() throws Exception {
        ConfirmationBroker waiting = process(Duration.ofMinutes(30));
        ConfirmationBroker other = process(Duration.ofMinutes(30));
        Workflow workflow = runningWorkflow();
        Future<ConfirmationBroker.Ended> ended = awaitWithSecretField(waiting, workflow);
        String id = workflow.waitingId();

        DecisionResult elsewhere = other.decide(id, Decision.APPROVE, OWNER,
                new CardSecrets(java.util.Map.of("apiKey", "sk-typed-2")));

        assertThat(elsewhere.accepted()).isFalse();
        assertThat(elsewhere.code()).isEqualTo("confirmation.elsewhere");
        assertThat(jdbc.queryForObject("SELECT status FROM quring_confirmation WHERE confirmation_id = ?",
                String.class, id)).as("the card still waits and can be pressed where the turn runs").isEqualTo("waiting");
        assertThat(waiting.decide(id, Decision.APPROVE, OWNER, new CardSecrets(java.util.Map.of("apiKey", "sk-typed-2")))
                .accepted()).isTrue();
        assertThat(ended.get().secrets().get("apiKey")).isEqualTo("sk-typed-2");
    }

    private Future<ConfirmationBroker.Ended> awaitIssuing(ConfirmationBroker broker, Workflow workflow) {
        return pool.submit(() -> broker.await(workflow, "conv-" + workflow.id, OWNER, "EditPeople",
                new ConfirmCard(List.of("Make an account"), List.of(), null, List.of(), List.of("password")), List.of()));
    }

    @Test
    void aValueTheWriteMakesGoesBackOnlyToTheDecisionThatReleasedItAndAnotherInstanceIsRefusedThatDecision()
            throws Exception {
        ConfirmationBroker waiting = process(Duration.ofMinutes(30));
        ConfirmationBroker other = process(Duration.ofMinutes(30));
        Workflow workflow = runningWorkflow();
        Future<ConfirmationBroker.Ended> ended = awaitIssuing(waiting, workflow);
        String id = workflow.waitingId();
        assertThat(id).startsWith("conf-issuing-");

        // a card that makes a value is decided where its write runs, so the value can come back in the answer
        DecisionResult elsewhere = other.decide(id, Decision.APPROVE, OWNER);
        assertThat(elsewhere.code()).isEqualTo("confirmation.elsewhere");
        assertThat(jdbc.queryForObject("SELECT status FROM quring_confirmation WHERE confirmation_id = ?",
                String.class, id)).isEqualTo("waiting");

        CompletableFuture<DecisionResult> pressed = CompletableFuture.supplyAsync(
                () -> waiting.decide(id, Decision.APPROVE, OWNER), pool);
        ConfirmationBroker.Ended result = ended.get();
        assertThat(result.outcome()).isEqualTo(ConfirmationBroker.Outcome.APPROVED);
        waiting.issued(id, java.util.Map.of("password", "pw-made-1"));

        assertThat(pressed.get().issued()).containsEntry("password", "pw-made-1");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_confirmation WHERE tool LIKE ?", Integer.class,
                "%pw-made-1%")).isZero();
        assertThat(waiting.decide(id, Decision.APPROVE, OWNER).accepted()).as("a second press finds it used").isFalse();
    }

    @Test
    void onlyTheSessionOwnerDecidesAndAnUnknownConfirmationIsRefused() throws Exception {
        ConfirmationBroker broker = process(Duration.ofMinutes(30));
        Workflow workflow = runningWorkflow();
        Future<ConfirmationBroker.Ended> ended = await(broker, workflow);
        String id = workflow.waitingId();

        assertThat(broker.decide(id, Decision.APPROVE, "someone-else").code()).isEqualTo("auth.forbidden");
        assertThat(broker.decide(id, Decision.APPROVE, null).code()).isEqualTo("auth.forbidden");
        assertThat(broker.decide("conf-unknown", Decision.APPROVE, OWNER).code()).isEqualTo("confirmation.notFound");
        assertThat(jdbc.queryForObject("SELECT status FROM quring_confirmation WHERE confirmation_id = ?",
                String.class, id)).isEqualTo("waiting");

        assertThat(broker.decide(id, Decision.REJECT, OWNER).accepted()).isTrue();
        assertThat(ended.get().outcome()).isEqualTo(ConfirmationBroker.Outcome.REJECTED);
    }

    @Test
    void aConfirmationExpiresByTheDatabaseClockAndALateDecisionIsRefused() throws Exception {
        ConfirmationBroker broker = process(Duration.ofSeconds(1));
        Workflow workflow = runningWorkflow();
        Future<ConfirmationBroker.Ended> ended = await(broker, workflow);
        String id = workflow.waitingId();

        assertThat(ended.get().outcome()).isEqualTo(ConfirmationBroker.Outcome.EXPIRED);

        assertThat(broker.decide(id, Decision.APPROVE, OWNER).code()).isEqualTo("confirmation.expired");
        assertThat(workflow.confirmationStates()).containsExactly("waiting", "expired");
    }

    @Test
    void aWorkflowThatIsNoLongerRunningTakesNoDecisionAndTheWaitingEnds() throws Exception {
        ConfirmationBroker waiting = process(Duration.ofMinutes(30));
        ConfirmationBroker other = process(Duration.ofMinutes(30));
        Workflow workflow = runningWorkflow();
        Future<ConfirmationBroker.Ended> ended = await(waiting, workflow);
        String id = workflow.waitingId();
        jdbc.update("UPDATE quring_workflow SET workflow_status = 'interrupted' WHERE workflow_id = ?", workflow.id);

        DecisionResult late = other.decide(id, Decision.APPROVE, OWNER);

        assertThat(late.accepted()).isFalse();
        assertThat(late.code()).isEqualTo("confirmation.expired");
        assertThat(ended.get().outcome()).isEqualTo(ConfirmationBroker.Outcome.CANCELLED);
    }

    @Test
    void stoppingTheWorkflowCancelsTheWaitingAndTheRowCarriesNoText() throws Exception {
        ConfirmationBroker broker = process(Duration.ofMinutes(30));
        Workflow workflow = runningWorkflow();
        Future<ConfirmationBroker.Ended> ended = await(broker, workflow);
        String id = workflow.waitingId();

        assertThat(jdbc.queryForMap("SELECT * FROM quring_confirmation WHERE confirmation_id = ?", id)
                .values().toString()).doesNotContain("Insert 3 rows").doesNotContain("Affects table");
        assertThat(jdbc.queryForObject("SELECT summary_bytes FROM quring_confirmation WHERE confirmation_id = ?",
                Integer.class, id)).isEqualTo("Insert 3 rows into orders".length() + "Affects table: orders".length());

        workflow.cancelled.set(true);

        assertThat(ended.get().outcome()).isEqualTo(ConfirmationBroker.Outcome.CANCELLED);
        assertThat(workflow.confirmationStates()).containsExactly("waiting", "cancelled");
        assertThat(broker.decide(id, Decision.APPROVE, OWNER).code()).isEqualTo("confirmation.expired");
    }

    @Test
    void theWordsRewrittenWhereThePressLandedReachTheProcessThatWaits() throws Exception {
        ConfirmationBroker waiting = process(Duration.ofMinutes(5));
        ConfirmationBroker pressed = process(Duration.ofMinutes(5));
        Workflow workflow = runningWorkflow();
        ConfirmCard card = ConfirmCard.message(List.of("Send a message to Ada"),
                new Entry.Confirmation.Message("Ada", "direct", "u2", "Draft", List.of(), null, null));
        Future<ConfirmationBroker.Ended> ended = pool.submit(() -> waiting.await(workflow, "conv-" + workflow.id, OWNER,
                "SendRoomMessage", card, List.of()));

        assertThat(pressed.decide(workflow.waitingId(), Decision.APPROVE, OWNER, CardSecrets.NONE, Map.of(),
                "Rewritten").accepted()).isTrue();

        assertThat(ended.get(10, TimeUnit.SECONDS).text()).isEqualTo("Rewritten");
    }

    @Test
    void housekeepingCancelsWhatNobodyWaitsForExpiresTheOverdueAndDeletesTheLongEnded() throws Exception {
        RelayHousekeeping housekeeping = new RelayHousekeeping(new InMemoryWorkflowTokenStore(), repository,
                transactionManager, Clock.systemUTC(), texts);
        ConfirmationBroker broker = process(Duration.ofMinutes(30));
        Workflow orphan = runningWorkflow();
        Future<ConfirmationBroker.Ended> waiting = await(broker, orphan);
        String orphanId = orphan.waitingId();
        pool.shutdownNow();                    // 기다리던 스레드가 사라졌다(프로세스가 죽은 것과 같다)
        jdbc.update("UPDATE quring_workflow SET workflow_status = 'interrupted' WHERE workflow_id = ?", orphan.id);
        String overdue = "conf-" + UUID.randomUUID();
        jdbc.update("INSERT INTO quring_confirmation (confirmation_id, session_id, workflow_id, owner_id, tool, "
                + "summary_bytes, status, created_at, expires_at) VALUES (?, 'c', ?, ?, 't', 1, 'waiting', "
                + "CURRENT_TIMESTAMP, ?)", overdue, runningWorkflow().id, OWNER,
                Timestamp.valueOf(LocalDateTime.now().minusMinutes(1)));
        String ended = "conf-" + UUID.randomUUID();
        jdbc.update("INSERT INTO quring_confirmation (confirmation_id, session_id, workflow_id, owner_id, tool, "
                + "summary_bytes, status, created_at, expires_at) VALUES (?, 'c', 't', ?, 't', 1, 'rejected', "
                + "CURRENT_TIMESTAMP, ?)", ended, OWNER, Timestamp.valueOf(LocalDateTime.now().minusHours(2)));

        assertThat(housekeeping.sweep()).isPositive();

        assertThat(jdbc.queryForObject("SELECT status FROM quring_confirmation WHERE confirmation_id = ?",
                String.class, orphanId)).isEqualTo("cancelled");
        assertThat(jdbc.queryForObject("SELECT status FROM quring_confirmation WHERE confirmation_id = ?",
                String.class, overdue)).isEqualTo("expired");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_confirmation WHERE confirmation_id = ?",
                Integer.class, ended)).isZero();
        assertThat(waiting).isNotNull();
    }
}
