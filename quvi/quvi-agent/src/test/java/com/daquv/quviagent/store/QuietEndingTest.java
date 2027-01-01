package com.daquv.quviagent.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.store.SessionStore.TurnStarter;

/**
 * invariant — a turn that news opened may end with nothing said: the exact marker as its one message is neither kept nor
 * streamed, not even in part, leaves nothing unread, and the end of the turn says so, streamed and replayed. In no turn does the marker itself reach a person: where the turn may
 * not end so, whoever takes it over says what stands in its place, or asks the agent again. Every other text is shown whole and in order.
 *
 * <p>incident 2026-12-26 — "NO_REPLY" stood as an answer in the default chat, turn after turn.
 *
 * Rule: SBS-C10
 */
@SpringBootTest
class QuietEndingTest {

    private static final String NEWS = "1 update from handed-over work.";
    private static final String NO_ANSWER = "답을 받지 못했습니다. 다시 말씀해 주세요.";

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

    private final String ada = "person:ada-" + UUID.randomUUID().toString().substring(0, 8);
    private final List<OrchestratorEvent> seen = new ArrayList<>();
    private final String turn = "turn-" + UUID.randomUUID().toString().substring(0, 8);
    private DbSessionStore store;
    private String chat;
    private WorkflowLog log;

    @BeforeEach
    void chat() {
        store = new DbSessionStore(sessions, workflows, nodes, members, events, generations, texts, transactionManager,
                Clock.systemUTC(), new AgentInstance("quiet", "boot-quiet"));
        chat = "s-" + UUID.randomUUID();
        store.open(chat, null, "nativeloop", ada);
    }

    @Test
    void theExactMarkerLeavesNothing_evenSplitOverPieces() {
        begin(NEWS);
        piecesOf("m1", "NO", "_REP", "LY", "\n");
        done("m1", "NO_REPLY\n");
        followUps();
        end(WorkflowStatus.COMPLETED);

        assertThat(shown()).containsExactly("user:" + NEWS);
        assertThat(kept()).containsExactly(NEWS);
        assertThat(store.find(chat, ada).orElseThrow().answeredAt()).isNull();
        assertThat(store.find(chat, ada).orElseThrow().unread()).isFalse();
        assertThat(store.toCheck(ada)).isEmpty();
        assertThat(store.find(chat, ada).orElseThrow().state()).isEqualTo("idle");
        assertThat(endsQuietly()).as("as it ends, opened again, and on the page of the past it stands on")
                .containsExactly(true, true, true);
    }

    @ParameterizedTest
    @ValueSource(strings = {"FAILED", "INTERRUPTED"})
    void aTurnThatDidNotCompleteIsNeverSaidToHaveEndedQuietly(WorkflowStatus status) {
        begin(NEWS);
        done("m1", "NO_REPLY");
        end(status);

        assertThat(endsQuietly()).containsExactly(false, false, false);
    }

    @Test
    void aTurnThatCompletedWithoutAWordOrTheMarkerIsNotSaidToHaveEndedQuietly() {
        begin(NEWS);
        end(WorkflowStatus.COMPLETED);

        assertThat(endsQuietly()).containsExactly(false, false, false);
    }

    @Test
    void aTextThatOnlyBeginsLikeTheMarkerIsShownWholeAndInOrder() {
        begin(NEWS);
        piecesOf("m1", "NO_", "REPLY", " came from the customer");
        done("m1", "NO_REPLY came from the customer");
        end(WorkflowStatus.COMPLETED);

        assertThat(shown()).containsExactly("user:" + NEWS, "started:m1", "NO_REPLY came from the customer",
                "agent:NO_REPLY came from the customer");
        assertThat(kept()).contains("NO_REPLY came from the customer");
        assertThat(store.find(chat, ada).orElseThrow().unread()).isTrue();
        assertThat(endsQuietly()).containsExactly(false, false, false);
    }

    @Test
    void wordsSaidBeforeTheMarkerStillCountAsAnAnswer() {
        begin(NEWS);
        done("m1", "The report is ready.");
        done("m2", "NO_REPLY");
        end(WorkflowStatus.COMPLETED);

        assertThat(kept()).containsExactly(NEWS, "The report is ready.");
        assertThat(store.find(chat, ada).orElseThrow().unread()).isTrue();
    }

    @Test
    void onceAPersonSpeaksInTheTurnItDoesNotEndWithNothing() {
        begin(NEWS);
        piecesOf("m1", "NO_");
        said("And what about the second one?", true);
        done("m1", "NO_REPLY");
        end(WorkflowStatus.COMPLETED);

        assertThat(shown()).containsExactly("user:" + NEWS, "user:And what about the second one?", "agent:" + NO_ANSWER);
        assertThat(kept()).containsExactly(NEWS, "And what about the second one?", NO_ANSWER);
        assertThat(store.find(chat, ada).orElseThrow().answeredAt()).isNotNull();
    }

    @Test
    void anAnswerGivenBeforeAPersonSpokeIsNotTheAnswerToThem() {
        begin(NEWS);
        done("m1", "The report is ready.");
        said("And the second one?", true);
        done("m2", "NO_REPLY");
        end(WorkflowStatus.COMPLETED);

        assertThat(kept()).containsExactly(NEWS, "The report is ready.", "And the second one?", NO_ANSWER);
    }

    @Test
    void aPersonsWordsThatTookTheTurnMeantForTheNewsAreAnswered_inTheirLanguage() {
        store.languageOf(person -> person.equals(ada) ? "en" : "ko");
        store.stampNextStarter(chat, new TurnStarter(SubSessionStore.STARTED_BY_REPORT, null, NEWS));
        beginStamped("Can you hear me?");
        done("m1", "NO_REPLY");
        end(WorkflowStatus.COMPLETED);

        assertThat(kept()).containsExactly("Can you hear me?", "No answer came. Please say it again.");
        assertThat(store.find(chat, ada).orElseThrow().answeredAt()).isNotNull();
    }

    @Test
    void newsThatMustNotGoUnsaidLeavesASentenceAndStaysUnread() {
        store.stampNextStarter(chat, new TurnStarter(SubSessionStore.STARTED_BY_REPORT, null, null));
        beginStamped(NEWS);
        piecesOf("m1", "NO", "_REPLY");
        done("m1", "NO_REPLY");
        end(WorkflowStatus.COMPLETED);

        assertThat(shown()).containsExactly("user:" + NEWS, "started:m1", "agent:" + NO_ANSWER);
        assertThat(store.find(chat, ada).orElseThrow().unread()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"The build is green.\n\nNO_REPLY", "NO_REPLY\n\nThe build is green.",
            "The build is green.\n**no_reply**\n", "`NO_REPLY.`\nThe build is green."})
    void aMarkerOnALineOfItsOwnIsTakenOutOfWhatIsSaid(String text) {
        begin(NEWS);
        piecesOf("m1", text.split("(?<=\\G.{3})"));
        done("m1", text);
        end(WorkflowStatus.COMPLETED);

        assertThat(kept()).containsExactly(NEWS, "The build is green.");
        assertThat(String.join("", shown())).contains("The build is green.").doesNotContainIgnoringCase("NO_REPLY");
        assertThat(store.find(chat, ada).orElseThrow().unread()).isTrue();
    }

    @Test
    void anAnswerKeptBeforeTheMarkerWasTakenOutIsReadWithoutIt() {
        beginStamped("Can you hear me?");
        store.writeMessage(chat, turn, new Entry.AgentMessage("m1", "NO_REPLY"), null, store.maxEventNo(chat) + 1, null);

        assertThat(kept()).containsExactly("Can you hear me?", "");
    }

    @ParameterizedTest
    @ValueSource(strings = {"덧붙일 말이 없습니다.", "Nothing to add."})
    void theSentenceThatOnceStoodForTheMarkerIsReadAsNothing(String sentence) {
        beginStamped("Can you hear me?");
        done("m1", sentence);
        done("m2", "I wrote: " + sentence);
        end(WorkflowStatus.COMPLETED);

        assertThat(kept()).containsExactly("Can you hear me?", "", "I wrote: " + sentence);
    }

    @Test
    void whoeverTakesTheTurnOverGetsItsWords_andWhereItAsksAgainNoAnswerStands() {
        List<String> given = new ArrayList<>();
        store.whenUnanswered((session, workflow, person, words) -> {
            given.addAll(words);
            return null;
        });
        begin(NEWS);
        said("And the second one?", true);
        done("m1", "NO_REPLY");
        end(WorkflowStatus.COMPLETED);

        assertThat(given).containsExactly(NEWS, "And the second one?");
        assertThat(kept()).containsExactly(NEWS, "And the second one?");
        assertThat(endsQuietly()).containsExactly(false, false, false);
    }

    @Test
    void whenTakingItOverFailsTheSentenceStands() {
        store.whenUnanswered((session, workflow, person, words) -> {
            throw new IllegalStateException("down");
        });
        beginStamped("Can you hear me?");
        done("m1", "NO_REPLY");
        end(WorkflowStatus.COMPLETED);

        assertThat(kept()).containsExactly("Can you hear me?", NO_ANSWER);
    }

    @Test
    void aMarkerIsNotShownWhenTheTurnIsStoppedOnIt() {
        beginStamped("Can you hear me?");
        piecesOf("m1", "NO_REPLY");
        end(WorkflowStatus.INTERRUPTED);

        assertThat(shown()).containsExactly("user:Can you hear me?", "started:m1");
    }

    @Test
    void inATurnAPersonOpenedTheStartOfAnAnswerIsNotHeld_andAMarkerAfterTheAnswerLeavesNoText() {
        beginStamped("Can you hear me?");
        log.emit(new OrchestratorEvent.EntryStarted(turn, new Entry.AgentMessage("m1", "")));
        assertThat(shown()).containsExactly("user:Can you hear me?", "started:m1");
        done("m1", "Yes.");
        piecesOf("m2", "NO_REPLY");
        done("m2", "NO_REPLY");
        end(WorkflowStatus.COMPLETED);

        assertThat(kept()).containsExactly("Can you hear me?", "Yes.", "");
    }

    @Test
    void whatCameBeforeAStopStays() {
        beginStamped("Can you hear me?");
        piecesOf("m1", "Yes, I", " can\n", "NO_REPLY");
        end(WorkflowStatus.INTERRUPTED);

        assertThat(kept()).containsExactly("Can you hear me?", "Yes, I can\n");
    }

    @Test
    void whatWasHeldWhenATurnIsStoppedIsNotLost() {
        begin(NEWS);
        piecesOf("m1", "NO_");
        end(WorkflowStatus.INTERRUPTED);

        assertThat(shown()).containsExactly("user:" + NEWS, "started:m1", "NO_");
    }

    @ParameterizedTest
    @ValueSource(strings = {"NO_ACTION\nThe build is green.", "\n**NO_ACTION**\n\nThe build is green.", "The build is green.\nNO_ACTION"})
    void anAnswerWithTheRetiredMarkStandsWholeWithoutIt(String text) {
        begin(NEWS);
        piecesOf("m1", text.split("(?<=\\G.{3})"));
        done("m1", text);
        end(WorkflowStatus.COMPLETED);

        assertThat(kept()).containsExactly(NEWS, "The build is green.");
        assertThat(String.join("", shown())).doesNotContain("NO_ACTION").contains("The build is green.");
        assertThat(store.find(chat, ada).orElseThrow().unread()).isTrue();
        assertThat(endsQuietly()).containsExactly(false, false, false);
    }

    @Test
    void theRetiredMarkAloneIsTheMarker() {
        begin(NEWS);
        piecesOf("m1", "NO_", "ACTION");
        done("m1", "NO_ACTION");
        end(WorkflowStatus.COMPLETED);

        assertThat(shown()).containsExactly("user:" + NEWS);
        assertThat(endsQuietly()).containsExactly(true, true, true);
    }

    @Test
    void theRetiredMarkAloneHidesNoNewsThatMustBeTold() {
        store.stampNextStarter(chat, new TurnStarter(SubSessionStore.STARTED_BY_REPORT, null, null));
        beginStamped(NEWS);
        done("m1", "NO_ACTION");
        end(WorkflowStatus.COMPLETED);

        assertThat(kept()).containsExactly(NEWS, NO_ANSWER);
        assertThat(store.find(chat, ada).orElseThrow().unread()).isTrue();
    }

    @Test
    void anAnswerKeptWithAFieldOfAnEarlierVersionIsReadWhole() {
        begin(NEWS);
        done("m1", "The build is green.\n\nAll tests passed.");
        end(WorkflowStatus.COMPLETED);
        String earlier = "{\"role\":\"agent\",\"id\":\"m1\",\"text\":\"The build is green.\\n\\nAll tests passed.\",\"noAction\":true}";
        new TransactionTemplate(transactionManager).executeWithoutResult(
                status -> new QuringTexts(texts).write(QuringTexts.WORKFLOW, turn, "m1", earlier));

        assertThat(kept()).containsExactly(NEWS, "The build is green.\n\nAll tests passed.");
        assertThat(endsQuietly()).containsExactly(false, false, false);
    }

    private void begin(String opening) {
        store.stampNextStarter(chat, new TurnStarter(SubSessionStore.STARTED_BY_REPORT, null, opening));
        beginStamped(opening);
    }

    private void beginStamped(String opening) {
        log = store.beginWorkflow(chat, turn, ada, seen::add);
        log.emit(new OrchestratorEvent.WorkflowStarted(turn));
        said(opening, false);
    }

    private void said(String text, boolean joined) {
        log.emit(new OrchestratorEvent.EntryCompleted(turn, new Entry.UserMessage("u-" + UUID.randomUUID(), text, joined,
                null, List.of())));
    }

    private void piecesOf(String id, String... pieces) {
        log.emit(new OrchestratorEvent.EntryStarted(turn, new Entry.AgentMessage(id, "")));
        for (String piece : pieces) {
            log.emit(new OrchestratorEvent.MessageDelta(turn, id, piece));
        }
    }

    private void done(String id, String text) {
        log.emit(new OrchestratorEvent.EntryCompleted(turn, new Entry.AgentMessage(id, text)));
    }

    private void followUps() {
        log.emit(new OrchestratorEvent.EntryCompleted(turn, new Entry.FollowUps("f1", List.of("What next?"))));
    }

    private void end(WorkflowStatus status) {
        log.emit(new OrchestratorEvent.WorkflowCompleted(turn, status, null));
    }

    /** Whether the turn's end says it was quiet — streamed, replayed whole, and replayed from the recent turns. */
    private List<Boolean> endsQuietly() {
        SessionStore.Attachment whole = store.attach(chat, ada, 0, e -> { });
        whole.detach().run();
        SessionStore.Attachment recent = store.attachRecent(chat, ada, 1, e -> { });
        recent.detach().run();
        return Stream.of(seen.stream(), whole.replay().stream().map(FeedEvent::event),
                recent.replay().stream().map(FeedEvent::event))
                .map(events -> events.filter(OrchestratorEvent.WorkflowCompleted.class::isInstance)
                        .map(OrchestratorEvent.WorkflowCompleted.class::cast).toList())
                .map(ends -> {
                    assertThat(ends).hasSize(1);
                    return ends.get(0).quiet();
                }).toList();
    }

    private List<String> kept() {
        return store.turnEntries(chat, turn, ada).stream().map(SessionStore.StoredEntry::entry).map(e ->
                e instanceof Entry.UserMessage u ? u.text() : e instanceof Entry.AgentMessage a ? a.text() : e.id())
                .toList();
    }

    private List<String> shown() {
        List<String> out = new ArrayList<>();
        for (OrchestratorEvent event : seen) {
            if (event instanceof OrchestratorEvent.EntryStarted s) {
                out.add("started:" + s.entry().id());
            } else if (event instanceof OrchestratorEvent.MessageDelta d) {
                out.add(d.delta());
            } else if (event instanceof OrchestratorEvent.EntryCompleted c) {
                out.add(c.entry() instanceof Entry.UserMessage u ? "user:" + u.text()
                        : c.entry() instanceof Entry.AgentMessage a ? "agent:" + a.text() : c.entry().id());
            }
        }
        return out;
    }
}
