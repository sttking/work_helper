package com.daquv.quviagent.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.coordination.InstanceRegistry;
import com.daquv.quviagent.store.SessionStore.Attachment;
import com.daquv.quviagent.store.SessionStore.EventPage;

import jakarta.persistence.EntityManagerFactory;

/**
 * property — opening a conversation from its recent turns reads the same number of rows however long the conversation is, and no
 * read of a conversation's past compares again the rows it already read. What was left out comes page by page — a page, too, costs
 * the same however long the conversation is — and the pages put together are the whole replay.
 *
 * Rule: SHL-C21
 */
@SpringBootTest
class OpeningCostTest {

    private static final String ADA = "person:ada";
    private static final int CALLS = 3;

    @Autowired
    private SessionStore store;
    @Autowired
    private EntityManagerFactory entityManagers;

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private InstanceRegistry instances;

    private Statistics statistics;
    private final String session = "conv-" + UUID.randomUUID().toString().substring(0, 8);

    @BeforeEach
    void count() {
        statistics = entityManagers.unwrap(SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        store.open(session, null, "nativeloop", ADA);
    }

    @AfterEach
    void stopCounting() {
        statistics.setStatisticsEnabled(false);
    }

    private String turn(int n) {
        String workflow = begin(n);
        end(workflow);
        return workflow;
    }

    private WorkflowLog log;

    private String begin(int n) {
        return begin(n, CALLS, "R".repeat(9_000));
    }

    private String begin(int n, int calls, String result) {
        String workflow = session + "-t" + n;
        log = store.beginWorkflow(session, workflow, e -> { });
        log.emit(new OrchestratorEvent.WorkflowStarted(workflow));
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.UserMessage(workflow + "-u", "question " + n, false)));
        for (int c = 0; c < calls; c++) {
            log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.ToolCall(workflow + "-c" + c, "lookup",
                    Map.of("q", "x"), "completed", result, null, null, null, null)));
        }
        return workflow;
    }

    private void end(String workflow) {
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.AgentMessage(workflow + "-a", "answer")));
        log.emit(new OrchestratorEvent.WorkflowCompleted(workflow, WorkflowStatus.COMPLETED, null));
    }

    private Attachment recent(int turns) {
        Attachment opened = store.attachRecent(session, ADA, turns, e -> { });
        opened.detach().run();
        return opened;
    }

    private List<FeedEvent> whole() {
        Attachment opened = store.attach(session, ADA, 0, e -> { });
        opened.detach().run();
        return opened.replay();
    }

    private long textRowsRead(Runnable open) {
        statistics.clear();
        open.run();
        return statistics.getEntityStatistics(QuringTextStore.class.getName()).getLoadCount();
    }

    @Test
    void openingReadsTheSameNumberOfRowsHoweverLongTheConversation() {
        for (int i = 0; i < 6; i++) {
            turn(i);
        }
        long shorter = textRowsRead(() -> recent(3));
        for (int i = 6; i < 24; i++) {
            turn(i);
        }

        assertThat(textRowsRead(() -> recent(3))).isEqualTo(shorter).isPositive();
    }

    private long rowsRead(Runnable read) {
        statistics.clear();
        read.run();
        return Arrays.stream(statistics.getQueries()).mapToLong(q -> statistics.getQueryStatistics(q).getExecutionRowCount())
                .sum();
    }

    @Test
    void anEarlierPageAndGoingOnReadTheSameNumberOfRowsHoweverLongTheConversation() {
        for (int i = 0; i < 40; i++) {
            shortTurn(i);
        }
        long page = rowsRead(() -> store.earlierEvents(session, ADA, recent(3).earlier(), 3));
        long goingOn = rowsRead(() -> goOnFrom(recent(3).earlier()));
        for (int i = 40; i < 120; i++) {
            shortTurn(i);
        }

        assertThat(rowsRead(() -> store.earlierEvents(session, ADA, recent(3).earlier(), 3))).isEqualTo(page).isPositive();
        assertThat(rowsRead(() -> goOnFrom(recent(3).earlier()))).isEqualTo(goingOn).isPositive();
    }

    // incident — 2026-12-29: the heartbeat read its one row during the first measurement, and the same page counted 650 rows and then 649.
    @Test
    void whatTheProgramReadsMeanwhileIsNotCounted() {
        for (int i = 0; i < 6; i++) {
            shortTurn(i);
        }
        Runnable read = () -> store.earlierEvents(session, ADA, recent(3).earlier(), 3);
        long alone = rowsRead(read);

        assertThat(rowsRead(() -> {
            CompletableFuture.runAsync(instances::heartbeat).join();
            read.run();
        })).isEqualTo(alone).isPositive();
    }

    private void shortTurn(int n) {
        begin(n, 6, "R");
        end(session + "-t" + n);
    }

    private void goOnFrom(long seq) {
        store.attach(session, ADA, seq, e -> { }).detach().run();
    }

    @Test
    void readingThePastNeverChecksTheRowsItReadForChanges() {
        turn(0);
        turn(1);
        statistics.clear();

        whole();
        store.earlierEvents(session, ADA, recent(1).earlier(), 1);

        assertThat(statistics.getEntityLoadCount()).isPositive();
        assertThat(statistics.getFlushCount()).isZero();
    }

    @Test
    void thePagesPutTogetherAreTheWholeReplay() {
        for (int i = 0; i < 7; i++) {
            turn(i);
        }
        Attachment opened = recent(2);
        List<FeedEvent> joined = new ArrayList<>(opened.replay());
        int pages = 0;
        for (long upTo = opened.earlier(); upTo > 0; pages++) {
            EventPage page = store.earlierEvents(session, ADA, upTo, 2);
            assertThat(page.events()).last().extracting(FeedEvent::seq).isEqualTo(upTo);
            joined.addAll(0, page.events());
            upTo = page.earlier();
        }

        assertThat(pages).isEqualTo(3);
        assertThat(joined).isEqualTo(whole());
    }

    @Test
    void thePagesOfSomeoneWhoDoesNotSeeEveryTurnAreTheirWholeReplayInUnbrokenNumbers() {
        for (int i = 0; i < 9; i++) {
            turn(i);
        }
        // Every third turn is only its requester's, and ada asked none of them.
        jdbc.update("UPDATE quring_event SET visibility = 'requester' WHERE session_id = ? AND workflow_id IN (?, ?, ?)", session,
                session + "-t1", session + "-t4", session + "-t7");
        Attachment opened = recent(2);
        List<FeedEvent> joined = new ArrayList<>(opened.replay());
        for (long upTo = opened.earlier(); upTo > 0;) {
            EventPage page = store.earlierEvents(session, ADA, upTo, 2);
            joined.addAll(0, page.events());
            upTo = page.earlier();
        }

        assertThat(joined).isEqualTo(whole());
        assertThat(joined).extracting(e -> e.event().toString()).noneMatch(e -> e.contains(session + "-t4"));
        assertThat(joined).last().extracting(e -> e.seq() >> SessionFeed.SUB_BITS).isEqualTo(jdbc.queryForObject(
                "SELECT COUNT(*) FROM quring_event WHERE session_id = ? AND visibility IS NULL", Long.class, session));
    }

    @Test
    void aRunningTurnIsGivenFromItsStartThoughLaterTurnsFillThePage() {
        turn(0);
        String running = begin(1);
        WorkflowLog longOne = log;
        for (int i = 2; i < 5; i++) {
            store.recordPersonMessage(session, ADA, "words " + i);
        }

        List<FeedEvent> replay = recent(1).replay();
        assertThat(replay).extracting(FeedEvent::event).contains(new OrchestratorEvent.WorkflowStarted(running));

        log = longOne;
        end(running);
    }

    @Test
    void aStreamCutRightAfterItWasToldWhereItStartsGoesOnFromThere() {
        for (int i = 0; i < 4; i++) {
            turn(i);
        }
        Attachment opened = recent(2);
        Attachment again = store.attach(session, ADA, opened.earlier(), e -> { });
        again.detach().run();

        assertThat(again.replay()).isEqualTo(opened.replay());
    }

    @Test
    void aConversationShorterThanThePageHasNothingEarlier() {
        turn(0);

        assertThat(recent(20).earlier()).isZero();
        assertThat(recent(20).replay()).isEqualTo(whole());
    }
}
