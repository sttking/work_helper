package com.daquv.quviagent.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.coordination.AgentInstance;

/**
 * incident — 2026-12-28: a conversation opened again after its process died began a new Codex thread, without what was said before.
 * The turn's start and end save the conversation's row while the id of the orchestrator's record is written to it; whichever read
 * the row first must not put the other's column back.
 */
@SpringBootTest
class OrchestratorRecordIdIsNotOverwrittenTest {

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

    private DbSessionStore store() {
        return new DbSessionStore(sessions, workflows, nodes, members, events, generations, texts, transactionManager,
                Clock.systemUTC(), new AgentInstance("a", "boot-a"));
    }

    @Test
    void aSaveThatReadTheRowEarlierLeavesTheRecordIdAsItWasWrittenMeanwhile() {
        DbSessionStore store = store();
        String session = "s-" + UUID.randomUUID().toString().substring(0, 8);
        String record = "record-" + session;
        store.open(session, SessionStore.PENDING_PREFIX + session, "codex", "person:user1");

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            QuringSession row = sessions.findById(session).orElseThrow();
            CompletableFuture.runAsync(() -> store.orchestratorSessionId(session, record)).join();
            row.setUpdatedAt(row.getUpdatedAt().plusSeconds(1));
            sessions.save(row);
        });

        assertThat(sessions.findById(session).orElseThrow().getOrchestratorSessionId()).isEqualTo(record);
    }
}
