package com.daquv.quviagent.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

import java.time.Clock;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quviagent.adapter.EventPosition;
import com.daquv.quviagent.adapter.NumberedReading;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.coordination.AgentInstance;

/**
 * invariant — the number a turn's record says it goes up to is never ahead of what the record holds: an agent that goes on after that
 * number misses nothing. It may be behind.
 *
 * Rule: AGH-C10d
 */
@SpringBootTest
class RecordedPositionTest {

    private static final String ADA = "person:ada";

    @Autowired
    private ApplicationContext context;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager transactions;

    private QuringWorkflowRepository workflows;
    private QuringNodeRepository nodes;
    private SessionStore here;
    private String session;
    private String turn;
    private WorkflowLog log;
    private long seq;

    @BeforeEach
    void aTurnRunsHere() {
        workflows = mock(QuringWorkflowRepository.class, delegatesTo(context.getBean(QuringWorkflowRepository.class)));
        nodes = mock(QuringNodeRepository.class, delegatesTo(context.getBean(QuringNodeRepository.class)));
        here = new DbSessionStore(context.getBean(QuringSessionRepository.class), workflows, nodes,
                context.getBean(QuringSessionMemberRepository.class), context.getBean(QuringEventRepository.class),
                context.getBean(QuringGenerationRepository.class), context.getBean(QuringTextStoreRepository.class),
                transactions, Clock.systemUTC(), new AgentInstance("here", "boot"));
        session = "position-" + UUID.randomUUID();
        here.open(session, null, "claude", ADA);
        begin();
    }

    private void begin() {
        turn = "turn-" + UUID.randomUUID();
        log = here.beginWorkflow(session, turn, ADA, event -> { });
        next(new OrchestratorEvent.WorkflowStarted(turn));
    }

    /** The next event of the session, as it comes over the wire. */
    private long next(OrchestratorEvent event) {
        log.emit(event, new EventPosition("life-1", "t1", ++seq));
        return seq;
    }

    private Long position() {
        return jdbc.queryForObject("SELECT orchestrator_seq FROM quring_workflow WHERE workflow_id = ?", Long.class, turn);
    }

    private void assertBothSay(long at) {
        assertThat(position()).isEqualTo(at);
        assertThat(log.recorded()).contains(new EventPosition("life-1", "t1", at));
    }

    private OrchestratorEvent piece(String text) {
        return new OrchestratorEvent.MessageDelta(turn, "m", text);
    }

    private OrchestratorEvent said(String text) {
        return new OrchestratorEvent.EntryCompleted(turn, new Entry.AgentMessage("m", text));
    }

    private OrchestratorEvent ended() {
        return new OrchestratorEvent.WorkflowCompleted(turn, WorkflowStatus.COMPLETED, null);
    }

    @Test
    void goesWithEveryEventThatIsWritten() {
        assertBothSay(1);
        next(new OrchestratorEvent.EntryStarted(turn, new Entry.AgentMessage("m", "")));
        assertBothSay(2);
        next(piece("one "));
        assertBothSay(3);
        next(said("one two"));
        assertBothSay(4);
        next(ended());
        assertBothSay(5);
    }

    @Test
    void waitsForTheNextWriteWhenTheEventItselfIsNotWritten() {
        next(new OrchestratorEvent.Notice(turn, "debug", "nothing to write"));
        assertBothSay(1);
        next(said("done"));
        assertBothSay(3);
    }

    @Test
    void waitsWhileAPieceOfTheAnswerIsHeldBack() {
        long start = next(new OrchestratorEvent.EntryStarted(turn, new Entry.AgentMessage("m", "")));
        next(piece("NO_"));
        log.turnEnd(Map.of("round", 1));
        assertBothSay(start);
        long shown = next(piece("one reads this"));
        assertBothSay(shown);
    }

    @Test
    void waitsForTheEndWhenTheAnswerWasOnlyTheMark() {
        long start = next(new OrchestratorEvent.EntryStarted(turn, new Entry.AgentMessage("m", "")));
        next(said("NO_REPLY"));
        next(new OrchestratorEvent.EntryCompleted(turn, new Entry.Compaction("c", 9, 3, "short")));
        assertBothSay(start);
        next(ended());
        assertBothSay(seq);
    }

    @Test
    void isNotAtTheEndWhenTheEndCouldNotBeWritten() {
        long start = next(new OrchestratorEvent.EntryStarted(turn, new Entry.AgentMessage("m", "")));
        next(said("NO_REPLY"));
        doThrow(new IllegalStateException("the database is away")).when(workflows).endUnlessCut(anyString(), anyString(), any());
        doThrow(new IllegalStateException("the database is away")).when(workflows).end(anyString(), anyString(), any());
        next(ended());
        assertBothSay(start);
    }

    @Test
    void staysBeforeAnEventThatCouldNotBeWritten_untilTheTurnIsRecordedAsEnded() {
        doThrow(new IllegalStateException("the database is away")).when(nodes).save(any());
        next(new OrchestratorEvent.EntryCompleted(turn, new Entry.Compaction("c", 9, 3, "short")));
        assertThat(log.failed()).isTrue();
        next(said("after it"));
        assertBothSay(1);
        next(ended());
        assertBothSay(seq);
    }

    @Test
    void isLeftAloneByAProcessThatIsNoLongerTheOwner() {
        jdbc.update("UPDATE quring_workflow SET owner_instance = 'there', owner_boot_id = 'other' WHERE workflow_id = ?", turn);
        next(said("late"));
        assertThat(position()).isEqualTo(1);
        assertThat(log.recorded()).as("the sidecar must keep what this process did not write").isEmpty();
    }

    @Test
    void isUnknownForATurnThatIsNotReadByNumber() {
        String plain = "turn-" + UUID.randomUUID();
        WorkflowLog other = here.beginWorkflow(session, plain, ADA, event -> { });
        other.emit(new OrchestratorEvent.WorkflowStarted(plain));
        other.emit(new OrchestratorEvent.WorkflowCompleted(plain, WorkflowStatus.COMPLETED, null));
        assertThat(other.recorded()).isEmpty();
        assertThat(jdbc.queryForMap("SELECT orchestrator_life, orchestrator_turn, orchestrator_seq FROM quring_workflow"
                + " WHERE workflow_id = ?", plain).values()).containsOnlyNulls();
    }

    @Test
    void theNextToAttachGetsTheLastTurnsPositionAndAHigherEpoch() {
        next(ended());
        begin();
        NumberedReading first = here.nextReading(session);
        next(said("more"));
        NumberedReading second = here.nextReading(session);
        assertThat(first.after()).isEqualTo(new EventPosition("life-1", "t1", 3));
        assertThat(second.after()).isEqualTo(new EventPosition("life-1", "t1", 4));
        assertThat(second.epoch()).isGreaterThan(first.epoch());
        assertThat(here.nextReading("no-such-conversation")).isNull();
    }
}
