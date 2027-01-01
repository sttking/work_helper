package com.daquv.quviagent.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.llm.dto.LlmMessage;

/**
 * invariant — once a running turn belongs to another process, nothing the process before it still does reaches the record or a screen:
 * no word, no step, no end and no failure. While it is the owner, every one of them does.
 *
 * Rule: AGH-C10c
 */
@SpringBootTest
class OnlyTheOwnerWritesATurnTest {

    private static final String ADA = "person:ada";
    private static final String BOOT = "boot-here";

    @Autowired
    private ApplicationContext context;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager transactions;

    private final List<OrchestratorEvent> shown = new CopyOnWriteArrayList<>();
    private String session;
    private String turn;
    private WorkflowLog log;

    @BeforeEach
    void aTurnRunsHere() {
        session = "owner-" + UUID.randomUUID();
        turn = "turn-" + UUID.randomUUID();
        SessionStore here = new DbSessionStore(context.getBean(QuringSessionRepository.class),
                context.getBean(QuringWorkflowRepository.class), context.getBean(QuringNodeRepository.class),
                context.getBean(QuringSessionMemberRepository.class), context.getBean(QuringEventRepository.class),
                context.getBean(QuringGenerationRepository.class), context.getBean(QuringTextStoreRepository.class),
                transactions, Clock.systemUTC(), new AgentInstance("here", BOOT));
        here.open(session, null, "claude", ADA);
        log = here.beginWorkflow(session, turn, ADA, shown::add);
        log.emit(new OrchestratorEvent.WorkflowStarted(turn));
        log.emit(new OrchestratorEvent.EntryStarted(turn, new Entry.AgentMessage("m", "")));
        log.emit(new OrchestratorEvent.MessageDelta(turn, "m", "one "));
        shown.clear();
    }

    static Stream<Arguments> writes() {
        return Stream.of(
                write("a piece of the answer", (log, turn) -> log.emit(new OrchestratorEvent.MessageDelta(turn, "m", "two"))),
                write("the whole answer", (log, turn) -> log.emit(new OrchestratorEvent.EntryCompleted(turn, new Entry.AgentMessage("m", "one two")))),
                write("a step", (log, turn) -> log.emit(new OrchestratorEvent.EntryCompleted(turn, new Entry.Compaction("c", 9, 3, "short")))),
                write("a model message", (log, turn) -> log.message(LlmMessage.user("hello"))),
                write("the diagnosis of the end", (log, turn) -> log.turnEnd(Map.of("round", 1))),
                write("the end", (log, turn) -> log.emit(new OrchestratorEvent.WorkflowCompleted(turn, WorkflowStatus.COMPLETED, null))),
                write("a failure", (log, turn) -> log.emit(new OrchestratorEvent.WorkflowCompleted(turn, WorkflowStatus.FAILED, "gone"))));
    }

    private interface Write {
        void on(WorkflowLog log, String turn);
    }

    private static Arguments write(String name, Write write) {
        return Arguments.of(name, write);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("writes")
    void reachesTheRecordOnlyFromTheOwner(String name, Object write) {
        String before = record();
        moveTo("there");
        ((Write) write).on(log, turn);
        assertThat(record()).as("from the process before").isEqualTo(before);
        assertThat(shown).isEmpty();
        assertThat(log.failed()).as("the turn did not fail, it moved").isFalse();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("writes")
    void reachesTheRecordFromTheOwner(String name, Object write) {
        String before = record();
        ((Write) write).on(log, turn);
        assertThat(record()).isNotEqualTo(before);
    }

    @Test
    void staysSilentFromThenOn_eventsThatAreNotRecordedIncluded() {
        moveTo("there");
        log.emit(new OrchestratorEvent.MessageDelta(turn, "m", "two"));
        log.emit(new OrchestratorEvent.Notice(turn, "warn", "late"));
        log.emit(new OrchestratorEvent.WorkflowCompleted(turn, WorkflowStatus.FAILED, "the session process ended"));
        assertThat(shown).isEmpty();
        assertThat(status()).isEqualTo("running");
    }

    @Test
    void theOwnerCannotChangeBetweenTheLookAndTheWrite() throws Exception {
        CountDownLatch moved = new CountDownLatch(1);
        CountDownLatch commit = new CountDownLatch(1);
        Thread mover = new Thread(() -> new TransactionTemplate(transactions).executeWithoutResult(s -> {
            moveTo("there");
            moved.countDown();
            await(commit);
        }));
        mover.start();
        await(moved);
        String before = record();
        Thread late = new Thread(() -> log.emit(new OrchestratorEvent.MessageDelta(turn, "m", "two")));
        late.start();
        late.join(300);
        assertThat(late.isAlive()).as("the write waits for the move that is under way").isTrue();
        commit.countDown();
        late.join(5_000);
        mover.join(5_000);
        assertThat(record()).isEqualTo(before);
    }

    @Test
    void aSweepThatFoundTheOldOwnerGoneDoesNotCutTheTurnOfTheNewOne() {
        QuringWorkflowRepository workflows = context.getBean(QuringWorkflowRepository.class);
        moveTo("there");
        Integer cut = new TransactionTemplate(transactions).execute(s -> workflows.interruptRunning(turn, "here", BOOT,
                LocalDateTime.now(), "owner_lost"));
        assertThat(cut).isZero();
        assertThat(status()).isEqualTo("running");
    }

    private void moveTo(String instance) {
        jdbc.update("UPDATE quring_workflow SET owner_instance = ?, owner_boot_id = 'boot-there' WHERE workflow_id = ?", instance, turn);
    }

    private String status() {
        return jdbc.queryForObject("SELECT workflow_status FROM quring_workflow WHERE workflow_id = ?", String.class, turn);
    }

    /** Everything of the turn that is in the DB, its owner left out. */
    private String record() {
        Consumer<Map<String, Object>> plain = row -> {
            row.remove("OWNER_INSTANCE");
            row.remove("OWNER_BOOT_ID");
        };
        StringBuilder all = new StringBuilder();
        for (String sql : List.of("SELECT * FROM quring_workflow WHERE workflow_id = ?",
                "SELECT * FROM quring_node WHERE workflow_id = ? ORDER BY node_seq",
                "SELECT * FROM quring_event WHERE workflow_id = ? ORDER BY event_no",
                "SELECT * FROM quring_text_store WHERE entity_id = ? ORDER BY field_name")) {
            jdbc.queryForList(sql, turn).forEach(row -> {
                plain.accept(row);
                all.append(row).append('\n');
            });
        }
        return all.toString();
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }
}
