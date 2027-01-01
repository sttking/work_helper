package com.daquv.quviagent.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quviagent.coordination.AgentInstance;

/**
 * invariant — the owner of a conversation is the person who made it, however many join, and the one who asked is whoever
 * started the turn now running (none when no turn runs; the owner when the turn names no person); a conversation a person deleted (or
 * every participant left) reads as deleted, one that has ended reads as ended, and one never made is not there.
 *
 * Rule: SBX-C5
 */
@SpringBootTest
class DbSessionOwnersTest {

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

    private static String id() {
        return "c-" + UUID.randomUUID();
    }

    @Test
    void anOpenConversationIsActiveAndItsOwnerIsWhoMadeItEvenAfterOthersJoin() {
        DbSessionStore store = store();
        String session = id();
        store.open(session, null, "nativeloop", "owner1@example.com");
        store.addPerson(session, "guest1@example.com", null);

        SessionOwners.Standing standing = new DbSessionOwners(sessions, workflows).of(session).orElseThrow();

        assertThat(standing.ownerId()).isEqualTo("owner1@example.com");
        assertThat(standing.askerId()).as("no turn runs, so no one asked").isNull();
        assertThat(standing.state()).isEqualTo(SessionOwners.State.ACTIVE);
    }

    @Test
    void theAskerIsWhoStartedTheRunningTurnNotTheOwner() {
        DbSessionStore store = store();
        String session = id();
        store.open(session, null, "nativeloop", "owner1@example.com");
        store.addPerson(session, "guest1@example.com", null);
        store.startWorkflow(session, id(), "guest1@example.com", 1, null);

        SessionOwners.Standing standing = new DbSessionOwners(sessions, workflows).of(session).orElseThrow();

        assertThat(standing.ownerId()).isEqualTo("owner1@example.com");
        assertThat(standing.askerId()).isEqualTo("guest1@example.com");
    }

    @Test
    void aTurnWithNoPersonIsTheOwnersAndAFinishedTurnAsksNoOne() {
        DbSessionStore store = store();
        String session = id();
        store.open(session, null, "nativeloop", "owner1@example.com");
        String turn = id();
        store.startWorkflow(session, turn, null, 1, null);

        assertThat(new DbSessionOwners(sessions, workflows).of(session).orElseThrow().askerId())
                .isEqualTo("owner1@example.com");

        store.finishWorkflow(turn, DbSessionStore.STATUS_COMPLETED, 2);

        assertThat(new DbSessionOwners(sessions, workflows).of(session).orElseThrow().askerId()).isNull();
    }

    @Test
    void aConversationWithAnEndIsEnded() {
        String session = id();
        store().open(session, null, "nativeloop", "owner1@example.com");
        QuringSession row = sessions.findById(session).orElseThrow();
        row.setSessionEnd(LocalDateTime.now(Clock.systemUTC()));
        sessions.save(row);

        assertThat(new DbSessionOwners(sessions, workflows).of(session).orElseThrow().state()).isEqualTo(SessionOwners.State.ENDED);
    }

    @Test
    void aConversationEveryPersonLeftIsDeleted() {
        DbSessionStore store = store();
        String session = id();
        store.open(session, null, "nativeloop", "owner1@example.com");
        store.removePerson(session, "owner1@example.com");

        SessionOwners.Standing standing = new DbSessionOwners(sessions, workflows).of(session).orElseThrow();

        assertThat(standing.state()).isEqualTo(SessionOwners.State.DELETED);
    }

    @Test
    void aConversationNeverMadeIsNotThere() {
        assertThat(new DbSessionOwners(sessions, workflows).of(id())).isEmpty();
    }
}
