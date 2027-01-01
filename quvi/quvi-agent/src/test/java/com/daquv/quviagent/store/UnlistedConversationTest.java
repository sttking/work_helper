package com.daquv.quviagent.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.coordination.AgentInstance;

/**
 * Purpose: invariant — a conversation that work with no person opened in a person's name (a Starter Question verify) is
 * not in that person's list, first page or search, sends no list signal, and its turns call no turn watch (no
 * rating, no analysis intent) and are never among the finished turns that the harvest and Prospector
 * read. It is still the person's: they can read its turn. A conversation the person opened beside it is all of these.
 *
 * Rule: CVL-I13, SQ-I28
 */
@SpringBootTest
class UnlistedConversationTest {

    private static final String OPERATOR = "person:operator1";

    @Autowired
    private QuringSessionRepository sessions;
    @Autowired
    private QuringWorkflowRepository workflows;
    @Autowired
    private QuringNodeRepository nodes;
    @Autowired
    private QuringSessionMemberRepository members;
    @Autowired
    private QuringEventRepository events;
    @Autowired
    private QuringGenerationRepository generations;
    @Autowired
    private QuringTextStoreRepository texts;
    @Autowired
    private PlatformTransactionManager transactionManager;

    private final List<String> watched = new CopyOnWriteArrayList<>();
    private final List<String> signals = new CopyOnWriteArrayList<>();

    private DbSessionStore store() {
        DbSessionStore store = new DbSessionStore(sessions, workflows, nodes, members, events, generations, texts,
                transactionManager, Clock.systemUTC(), new AgentInstance("a", "boot-a"));
        store.watchTurns(new TurnWatch() {
            @Override
            public void ended(String sessionId, String workflowId, String person, String status) {
                watched.add(sessionId);
            }
        });
        store.watchList(OPERATOR, signal -> signals.add(signal.sessionId()));
        return store;
    }

    private static String turn(DbSessionStore store, String session) {
        String workflow = "turn-" + UUID.randomUUID().toString().substring(0, 8);
        WorkflowLog log = store.beginWorkflow(session, workflow, OPERATOR, e -> {
        });
        log.emit(new OrchestratorEvent.WorkflowStarted(workflow));
        log.emit(new OrchestratorEvent.EntryCompleted(workflow,
                new Entry.UserMessage("u-" + workflow, "지난달 지점별 매출", false)));
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.AgentMessage("a-" + workflow, "답")));
        log.emit(new OrchestratorEvent.WorkflowCompleted(workflow, WorkflowStatus.COMPLETED, null));
        return workflow;
    }

    @Test
    void anUnlistedConversationIsInNoListSendsNoSignalCallsNoWatchAndIsNoFinishedTurn() {
        DbSessionStore store = store();
        long universe = Math.abs(UUID.randomUUID().getMostSignificantBits() % 1_000_000_000L) + 10_000L;
        LocalDateTime before = LocalDateTime.now(Clock.systemUTC()).minusMinutes(1);
        String hidden = "c-" + UUID.randomUUID();
        store.open(hidden, null, "nativeloop", OPERATOR);
        store.unlist(hidden, "STARTER_VERIFY");
        store.stampUniverse(hidden, universe);
        String listed = "c-" + UUID.randomUUID();
        store.open(listed, null, "nativeloop", OPERATOR);
        store.stampUniverse(listed, universe);

        String hiddenTurn = turn(store, hidden);
        String listedTurn = turn(store, listed);

        assertThat(store.list(OPERATOR, null, null, 100)).extracting(SessionStore.SessionInfo::id)
                .contains(listed).doesNotContain(hidden);
        store.pin(listed, OPERATOR, true);
        assertThat(store.standing(OPERATOR, List.of())).extracting(SessionStore.SessionInfo::id).doesNotContain(hidden);
        assertThat(signals).contains(listed).doesNotContain(hidden);
        assertThat(watched).contains(listed).doesNotContain(hidden);
        FinishedTurns finished = new FinishedTurns(sessions, workflows);
        assertThat(finished.endedSince(universe, before)).extracting(FinishedTurns.Ended::workflowId)
                .containsExactly(listedTurn);
        assertThat(finished.endedAfter(universe, before)).extracting(FinishedTurns.Turn::workflowId)
                .containsExactly(listedTurn);
        // 그 사람의 것이기는 하다 — 그 턴을 연 일이 그 사람으로 답을 읽는다.
        assertThat(store.turnEntries(hidden, hiddenTurn, OPERATOR)).isNotEmpty();
    }
}
