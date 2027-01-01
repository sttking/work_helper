package com.daquv.quviagent.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.llm.dto.LlmMessage;

/**
 * invariant — what went to the agent with a request made by voice is kept apart from the request in the record: people read the
 * request alone, an agent that takes the conversation over reads both, and a process that goes on with the turn and hears the words
 * again does not put them back together.
 *
 * Rule: QAP-C24
 */
@SpringBootTest
class SpokenRequestTest {

    private static final String ADA = "person:ada";

    @Autowired
    private ApplicationContext context;

    private static void hears(SessionStore store, String session, String workflow, String words) {
        WorkflowLog log = store.beginWorkflow(session, workflow, ADA, e -> {
        });
        log.emit(new OrchestratorEvent.WorkflowStarted(workflow));
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.UserMessage("u-" + workflow, words, false)));
        log.emit(new OrchestratorEvent.WorkflowCompleted(workflow, WorkflowStatus.COMPLETED, null));
    }

    @Test
    void theRequestAndWhatWentWithItStayApart() {
        SessionStore store = OtherInstance.named(context, "one");
        String session = UUID.randomUUID().toString();
        String workflow = "turn-" + session;
        store.open(session, null, "nativeloop", ADA);
        String whole = store.keepSpoken(session, "Why did March fall?", "[Asked by voice]\n\nsaid");
        assertThat(whole).isEqualTo("Why did March fall?\n\n[Asked by voice]\n\nsaid");

        hears(store, session, workflow, whole);
        shownApart(store, session);
        hears(OtherInstance.named(context, "two"), session, workflow, whole);
        shownApart(store, session);

        assertThat(EntryMessages.of(store.entries(session, ADA, null, 10).stream().map(SessionStore.StoredEntry::entry).toList(),
                false)).extracting(LlmMessage::getContent).containsExactly(whole);
    }

    private static void shownApart(SessionStore store, String session) {
        List<SessionStore.StoredEntry> entries = store.entries(session, ADA, null, 10);
        assertThat(entries).extracting(SessionStore.StoredEntry::entry).singleElement().isInstanceOfSatisfying(
                Entry.UserMessage.class, m -> {
                    assertThat(m.text()).isEqualTo("Why did March fall?");
                    assertThat(m.spoken()).isEqualTo("[Asked by voice]\n\nsaid");
                });
    }
}
