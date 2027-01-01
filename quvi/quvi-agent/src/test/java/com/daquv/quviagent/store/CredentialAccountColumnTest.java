package com.daquv.quviagent.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quviagent.coordination.AgentInstance;

/**
 * Purpose: invariant — the account a pool handed a conversation is kept on the conversation's own row, so a restart opens
 * the conversation on the same account, and handing the account back clears it. A conversation that does not exist keeps
 * nothing.
 */
@SpringBootTest
class CredentialAccountColumnTest {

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
    void theAccountStaysOnTheConversationRowUntilItIsHandedBack() {
        DbSessionStore store = store();
        String session = "s-" + UUID.randomUUID().toString().substring(0, 8);
        store.open(session, null, "claude", "person:user1");

        assertThat(store.credentialAccount(session)).isEmpty();
        store.credentialAccount(session, "team-a");
        assertThat(store().credentialAccount(session)).contains("team-a");
        store.credentialAccount(session, null);
        assertThat(store.credentialAccount(session)).isEmpty();
    }

    @Test
    void anUnknownConversationKeepsNothing() {
        DbSessionStore store = store();
        store.credentialAccount("missing", "team-a");
        assertThat(store.credentialAccount("missing")).isEmpty();
    }
}
