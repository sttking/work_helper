package com.daquv.quviagent.adapter.claude;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.store.SessionOwners;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.store.WorkflowLog;

/**
 * incident — 2026-12-24 (#12358): the sidecar numbers its turns and messages from one in every container, and those numbers went
 * into the store as they were. From the second Claude Code conversation on, a turn was not recorded as running, so a service that
 * asks who is asking was told no one and `gh` was refused; and its first message was written over another conversation's.
 *
 * Rule: AGH-I30, SBX-C5
 */
@SpringBootTest
class ClaudeTurnsStandApartTest {

    @Autowired
    private SessionStore store;
    @Autowired
    private SessionOwners owners;

    private String opened(String person) {
        String id = "c-" + UUID.randomUUID();
        store.open(id, null, "claude", person);
        return id;
    }

    /** 새 컨테이너의 사이드카가 첫 턴을 연다 — 끝내지는 않는다. */
    private void firstTurn(String session, String person, String words) throws Exception {
        ScenarioRunner run = new ScenarioRunner();
        run.run(WireScenarios.read("turn-join").subList(0, 2));
        run.process.feed("{\"type\":\"turn.started\",\"turnId\":\"t1\"}");
        run.process.feed("{\"type\":\"item.completed\",\"turnId\":\"t1\",\"item\":{\"type\":\"userMessage\",\"id\":\"u1\",\"text\":\""
                + words + "\",\"joined\":false}}");
        run.fed += 2;
        run.settle();
        WorkflowLog log = null;
        for (OrchestratorEvent e : run.events.events) {
            if (e instanceof OrchestratorEvent.WorkflowStarted started) {
                log = store.beginWorkflow(session, started.workflowId(), person, published -> { });
            }
            log.emit(e);
        }
    }

    private List<String> saidIn(String session, String person) {
        return store.entries(session, person, null, 20).stream().map(SessionStore.StoredEntry::entry)
                .filter(Entry.UserMessage.class::isInstance).map(e -> ((Entry.UserMessage) e).text()).toList();
    }

    @Test
    void whoAsksIsKnownInEveryConversationNotOnlyTheFirst() throws Exception {
        String one = opened("ada@example.com");
        String two = opened("bob@example.com");
        firstTurn(one, "ada@example.com", "first");
        firstTurn(two, "bob@example.com", "second");

        assertThat(owners.of(one).orElseThrow().askerId()).isEqualTo("ada@example.com");
        assertThat(owners.of(two).orElseThrow().askerId()).isEqualTo("bob@example.com");
    }

    @Test
    void oneConversationsWordsAreNotWrittenOverAnothers() throws Exception {
        String one = opened("ada@example.com");
        String two = opened("bob@example.com");
        firstTurn(one, "ada@example.com", "words of ada");
        firstTurn(two, "bob@example.com", "words of bob");

        assertThat(saidIn(one, "ada@example.com")).containsExactly("words of ada");
        assertThat(saidIn(two, "bob@example.com")).containsExactly("words of bob");
    }

    @Test
    void aConversationWhoseContainerWasMadeAgainKeepsItsEarlierTurns() throws Exception {
        String one = opened("ada@example.com");
        firstTurn(one, "ada@example.com", "before");
        firstTurn(one, "ada@example.com", "after");

        assertThat(saidIn(one, "ada@example.com")).containsExactly("before", "after");
    }
}
