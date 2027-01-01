package com.daquv.quviagent.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.store.SessionStore.SessionInfo;
import com.daquv.quviagent.store.SessionStore.Member;
import com.daquv.quviagent.store.SessionStore.StoredEntry;

/**
 * boundary — participants, who wrote each entry and who started each workflow are in the one DB: what one instance writes another
 * reads at once, and a message that called no agent sits in the same order as the workflows' entries.
 */
@SpringBootTest
class SessionParticipantsStoreTest {

    private static final String ADAPTER = "nativeloop";
    private static final String ADA = "person:ada";
    private static final String BOB = "person:bob";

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
    @Autowired
    private JdbcTemplate jdbc;

    private DbSessionStore instance(String name) {
        return new DbSessionStore(sessions, workflows, nodes, members, events, generations, texts,
                transactionManager, Clock.systemUTC(), new AgentInstance(name, "boot-" + name));
    }

    private static String id() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    @Test
    void aPersonAddedThroughOneInstanceIsAParticipantAtAnotherAtOnce() {
        DbSessionStore a = instance("a");
        DbSessionStore b = instance("b");
        String session = "conv-" + id();
        a.open(session, null, ADAPTER, ADA);

        assertThat(b.find(session, BOB)).isEmpty();
        a.addPerson(session, BOB, "Bob");

        assertThat(b.find(session, BOB)).map(SessionInfo::ownerId).contains(ADA);
        assertThat(b.list(BOB, null, null, 10)).extracting(SessionInfo::id).contains(session);
        assertThat(b.members(session)).extracting(Member::id, Member::kind, Member::name)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(ADA, "person", null),
                        org.assertj.core.groups.Tuple.tuple(DbSessionStore.agentIdOf(session), "agent",
                                "default"),
                        org.assertj.core.groups.Tuple.tuple(BOB, "person", "Bob"));

        assertThat(b.removePerson(session, BOB)).isTrue();
        assertThat(a.find(session, BOB)).isEmpty();
        assertThat(a.list(BOB, null, null, 10)).extracting(SessionInfo::id).doesNotContain(session);
        assertThat(a.memberNames(session)).containsEntry(BOB, "Bob");
    }

    @Test
    void theLastPersonLeavingHidesTheSessionWithoutDeletingIt() {
        DbSessionStore store = instance("a");
        String session = "conv-" + id();
        store.open(session, null, ADAPTER, ADA);

        assertThat(store.removePerson(session, ADA)).isTrue();

        assertThat(store.find(session, ADA)).isEmpty();
        assertThat(store.list(ADA, null, null, 10)).extracting(SessionInfo::id).doesNotContain(session);
        assertThat(sessions.findById(session)).isPresent();
        assertThat(store.removePerson(session, ADA)).as("already left").isFalse();
    }

    @Test
    void aTalkWithTheVoiceIsOneRowThatGrowsAndBelongsToOnePersonAndConversation() {
        DbSessionStore a = instance("a");
        DbSessionStore b = instance("b");
        String session = "conv-" + id();
        String other = "conv-" + id();
        a.open(session, null, ADAPTER, ADA);
        a.open(other, null, ADAPTER, ADA);
        String talk = UUID.randomUUID().toString();
        Entry.VoiceTalk.Line asked = new Entry.VoiceTalk.Line("person", "what changed?", 1_000);
        Entry.VoiceTalk.Line answered = new Entry.VoiceTalk.Line("voice", "orders rose", 2_000);

        assertThat(a.keepVoiceTalk(session, ADA, talk, List.of(asked))).isTrue();
        Entry.UserMessage typed = a.recordPersonMessage(session, ADA, "typed after it");
        assertThat(b.keepVoiceTalk(session, ADA, talk, List.of(asked, answered))).isTrue();
        assertThat(a.keepVoiceTalk(session, ADA, talk, List.of(asked))).as("an older text that came late").isTrue();

        assertThat(b.entries(session, ADA, null, 10)).extracting(StoredEntry::entry)
                .containsExactly(new Entry.VoiceTalk("voice-" + talk, List.of(asked, answered), ADA), typed);
        List<Entry> replayed = new ArrayList<>();
        SessionStore.Attachment attachment = b.attach(session, ADA, 0, e -> {
        });
        attachment.replay().forEach(e -> {
            if (e.event() instanceof OrchestratorEvent.EntryCompleted done) {
                replayed.add(done.entry());
            }
        });
        attachment.detach().run();
        assertThat(replayed).hasSize(2).contains(new Entry.VoiceTalk("voice-" + talk, List.of(asked, answered), ADA));

        assertThat(a.keepVoiceTalk(session, BOB, talk, List.of(asked, answered, asked))).isFalse();
        assertThat(a.keepVoiceTalk(other, ADA, talk, List.of(asked, answered, asked))).isFalse();
        assertThat(a.entries(other, ADA, null, 10)).isEmpty();
    }

    @Test
    void aMessageThatCalledNoAgentSitsAmongTheWorkflowsEntriesInEventOrderForPagesAndReplay() {
        DbSessionStore a = instance("a");
        DbSessionStore b = instance("b");
        String session = "conv-" + id();
        String workflow = "turn-" + id();
        a.open(session, null, ADAPTER, ADA);
        a.addPerson(session, BOB, "Bob");

        Entry.UserMessage first = a.recordPersonMessage(session, ADA, "before the turn");
        WorkflowLog log = a.beginWorkflow(session, workflow, BOB, e -> {
        });
        log.emit(new OrchestratorEvent.WorkflowStarted(workflow));
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.UserMessage("user-" + id(), "@default hi", false)));
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.AgentMessage("msg-" + id(), "hello")));
        log.emit(new OrchestratorEvent.WorkflowCompleted(workflow, WorkflowStatus.COMPLETED, null));
        Entry.UserMessage last = a.recordPersonMessage(session, BOB, "after the turn");

        List<StoredEntry> all = b.entries(session, BOB, null, 10);
        assertThat(all).extracting(s -> s.entry().id()).hasSize(4).first().isEqualTo(first.id());
        assertThat(all.get(3).entry().id()).isEqualTo(last.id());
        assertThat(all).extracting(StoredEntry::workflowId).containsExactly(null, workflow, workflow, null);
        assertThat(all).extracting(StoredEntry::authorKind).containsExactly("person", "person", "agent", "person");
        assertThat(all).extracting(StoredEntry::authorId).containsExactly(ADA, BOB,
                DbSessionStore.agentIdOf(session), BOB);

        List<StoredEntry> page = b.entries(session, BOB, last.id(), 2);
        assertThat(page).extracting(s -> s.entry().id()).containsExactly(all.get(1).entry().id(), all.get(2).entry().id());
        assertThat(b.entries(session, BOB, all.get(1).entry().id(), 5)).extracting(s -> s.entry().id())
                .containsExactly(first.id());

        List<String> replayed = new CopyOnWriteArrayList<>();
        SessionStore.Attachment attachment = b.attach(session, BOB, 0, e -> {
        });
        attachment.replay().forEach(e -> {
            if (e.event() instanceof OrchestratorEvent.EntryCompleted done) {
                replayed.add(done.entry().id());
            }
        });
        attachment.detach().run();
        assertThat(replayed).containsExactlyElementsOf(all.stream().map(s -> s.entry().id()).toList());
        assertThat(attachment.replay()).extracting(FeedEvent::seq).isSorted();
        assertThat(jdbc.queryForObject("SELECT user_id FROM quring_workflow WHERE workflow_id = ?", String.class,
                workflow)).isEqualTo(BOB);
    }

    @Test
    void aMessageWithNoKnownSpeakerReadsAsItsOwnersUserMessageOrTheDefaultAgentsEntry() {
        DbSessionStore store = instance("a");
        String session = "conv-" + id();
        String workflow = "turn-" + id();
        store.open(session, null, ADAPTER, ADA);
        WorkflowLog log = store.beginWorkflow(session, workflow, e -> {
        });
        log.emit(new OrchestratorEvent.WorkflowStarted(workflow));
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.UserMessage("user-1", "hi", false)));
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.AgentMessage("msg-1", "hello")));

        List<StoredEntry> read = store.entries(session, ADA, null, 10);

        assertThat(read).extracting(StoredEntry::authorKind).containsExactly("person", "agent");
        assertThat(read).extracting(StoredEntry::authorId).containsExactly(ADA,
                DbSessionStore.agentIdOf(session));
    }

    /** incident — two instances each numbered their own events from a stale count, so a posted message and a workflow's entry shared a number and replay skipped one. */
    @Test
    void eventNumbersStayDistinctWhenAnotherInstancePostsWhileAWorkflowRuns() {
        DbSessionStore a = instance("a");
        DbSessionStore b = instance("b");
        String session = "conv-" + id();
        String workflow = "turn-" + id();
        a.open(session, null, ADAPTER, ADA);
        a.addPerson(session, BOB, "Bob");

        b.recordPersonMessage(session, BOB, "first");
        WorkflowLog log = a.beginWorkflow(session, workflow, ADA, e -> {
        });
        log.emit(new OrchestratorEvent.WorkflowStarted(workflow));
        b.recordPersonMessage(session, BOB, "second, while the turn runs");
        log.emit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.AgentMessage("msg-" + id(), "hello")));
        a.recordPersonMessage(session, ADA, "third");
        log.emit(new OrchestratorEvent.WorkflowCompleted(workflow, WorkflowStatus.COMPLETED, null));

        List<Long> numbers = jdbc.queryForList("SELECT event_no FROM quring_event WHERE session_id = ?",
                Long.class, session);
        assertThat(numbers).hasSize(6).doesNotHaveDuplicates();
    }
}
