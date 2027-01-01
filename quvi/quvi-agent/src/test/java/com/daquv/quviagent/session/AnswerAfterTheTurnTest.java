package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.adapter.Answer;
import com.daquv.quviagent.adapter.SessionTools;
import com.daquv.quviagent.adapter.UserQuestion;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.store.RoomStore;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.store.SessionStore.Member;

/**
 * invariant — a question the turn did not wait on stays answerable after that turn has ended: its answer is the person's next
 * message, which names the question, and opens one turn however often it is sent. Whatever the person says instead answers
 * nothing: the question stays open until its card is answered, or the agent writes on it what the person plainly answered.
 * In a session of several people that message, like the question, is read by that person alone, before and after they share
 * the agent's answer.
 * In a room closed to agents no turn starts, by an answer either, and one that was starting when it was closed is stopped.
 *
 * Rule: AGH-I11, AGH-I26, AGH-I47, AGH-C5, MSG-I19, MSG-I21
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example",
        "test.mcp-server.url=http://127.0.0.1:1/mcp", "test.llm.model-type=vllm",
        "test.llm.model=test-model", "quvi.agent.orchestrator.relay-url=https://relay.internal:8443/mcp-relay"})
class AnswerAfterTheTurnTest {

    @TestConfiguration
    static class Beans {
        @Bean
        @Primary
        OrchestratorAdapters standingAdapters() {
            return new OrchestratorAdapters(List.of(new ScriptedOrchestrator("claude"), new ScriptedOrchestrator("codex")), "claude",
                    a -> true);
        }
    }

    @Autowired
    private SessionService sessions;
    @Autowired
    private SessionStore store;
    @Autowired
    private RoomService rooms;
    @Autowired
    private RoomStore roomStore;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void ada() {
        ScriptedOrchestrator.reset();
        TestPermissions.clear(jdbc);
        TestPermissions.account(jdbc, "ada");
        TestPermissions.account(jdbc, "bob");
    }

    // 첫 턴이 도는 중에 기다리지 않는 질문을 하나씩 내고 턴은 그대로 끝난다.
    private String asked(UserQuestion... questions) {
        asksDuringTheTurn(questions);
        String id = sessions.create("ada", "Ada", null, null, null, null, null, "codex").id();
        sessions.say(id, "ada", "ask me", null);
        return id;
    }

    private static void asksDuringTheTurn(UserQuestion... questions) {
        AtomicReference<ScriptedOrchestrator.Session> session = new AtomicReference<>();
        ScriptedOrchestrator.afterOpen = session::set;
        ScriptedOrchestrator.duringTurn = token -> {
            ScriptedOrchestrator.duringTurn = t -> { };
            session.get().events.submit(new OrchestratorEvent.EntryCompleted(session.get().runningWorkflowId().orElseThrow(),
                    new Entry.Question("call-q", "Which one?", List.of(), true, List.of(questions), null, true)));
        };
    }

    // 방마다 새로 선다 — 1:1 은 두 사람에게 하나라 앞 시험이 닫은 방이 다시 나온다.
    private String room() {
        return roomStore.openGroup(new Member("ada", Member.PERSON, "Ada", 0), List.of(new Member("bob", Member.PERSON, "Bob", 0)), null, true);
    }

    private void callInRoom(String room, String text) {
        sessions.askInRoom(room, "ada", text, null, null, null, any -> roomStore.callable(room, "codex", "QUVI"));
    }

    private static UserQuestion one(String text) {
        return new UserQuestion("", text, List.of(new UserQuestion.Option("A", null), new UserQuestion.Option("B", null)), false);
    }

    private static Answer picked(String label) {
        return Answer.ofCard(label, List.of(new Answer.Part(List.of(label), null)));
    }

    private Entry.Question question(String id) {
        return store.entries(id, "ada", null, 50).stream().map(SessionStore.StoredEntry::entry)
                .filter(Entry.Question.class::isInstance).map(Entry.Question.class::cast).findFirst().orElseThrow();
    }

    @Test
    void theAnswerOpensOneTurnWithThePersonsWordsHoweverOftenItIsSent() {
        String id = asked(one("Which one?"));
        assertThat(sessions.find(id, "ada").orElseThrow().state()).as("nothing waits on the person").isEqualTo("idle");
        assertThat(store.openQuestions(id, "ada")).hasSize(1);

        sessions.answer(id, "ada", "call-q", picked("B"));

        assertThat(ScriptedOrchestrator.SAID).containsExactly("ask me", "Which one?: B");
        assertThat(question(id).answer()).isEqualTo("B");
        assertThatThrownBy(() -> sessions.answer(id, "ada", "call-q", picked("A"))).isInstanceOf(SessionService.Rejected.class);
        assertThat(ScriptedOrchestrator.SAID).as("no second turn").hasSize(2);
    }

    @Test
    void whatThePersonSaysInsteadLeavesTheQuestionOpenToAnswerLater() {
        String id = asked(one("Which one?"));

        sessions.say(id, "ada", "how many are there?", null);

        assertThat(store.openQuestions(id, "ada")).hasSize(1);
        assertThat(question(id).answer()).isNull();
        assertThat(ScriptedOrchestrator.SAID).last().asString().endsWith("how many are there?");

        sessions.answer(id, "ada", "call-q", picked("B"));

        assertThat(store.openQuestions(id, "ada")).isEmpty();
        assertThat(ScriptedOrchestrator.SAID).last().isEqualTo("Which one?: B");
    }

    @Test
    void theAgentWritesAnAnswerOnlyOnTheOpenCardItNames() throws Exception {
        String id = asked(one("Which one?"));
        String no = question(id).no();
        SessionTools.Offer offer = ScriptedOrchestrator.OPENED.get(0).sessionTools().forTurn("ada", ZoneId.of("UTC"));
        assertThat(offer.preamble()).contains("card " + no + ": Which one?");

        assertThat(answerCard(offer, Map.of())).contains("Which one?", "\"card\":\"" + no + "\"");
        assertThat(answerCard(offer, Map.of("card", "99", "answers", List.of("B")))).contains("INVALID_ARGUMENT");
        assertThat(answerCard(offer, Map.of("card", no, "answers", List.of("A", "B")))).contains("INVALID_ARGUMENT");
        assertThat(store.openQuestions(id, "ada")).as("nothing was written").hasSize(1);

        assertThat(answerCard(offer, Map.of("card", no, "answers", List.of("B")))).contains("\"success\":true");

        assertThat(store.openQuestions(id, "ada")).isEmpty();
        assertThat(question(id).answer()).satisfies(a -> assertThat(SubSessionMessages.answeredByDefaultChat(a)).isTrue())
                .endsWith("B");
        assertThat(ScriptedOrchestrator.SAID).as("the agent goes on in its own turn").containsExactly("ask me");
        assertThat(ScriptedOrchestrator.OPENED.get(0).sessionTools().forTurn("ada", ZoneId.of("UTC")).preamble())
                .doesNotContain("Which one?");
        assertThatThrownBy(() -> sessions.answer(id, "ada", "call-q", picked("A"))).isInstanceOf(SessionService.Rejected.class);
    }

    private static String answerCard(SessionTools.Offer offer, Map<String, Object> arguments) throws Exception {
        return offer.handlers(Set::of, null).stream().filter(h -> h.canHandle("AnswerCard")).findFirst().orElseThrow()
                .execute(new WorkflowControl("wf", e -> { }), "t1", "AnswerCard", arguments);
    }

    @Test
    void severalAnswersSayWhichQuestionEachIsFor() {
        String id = asked(one("Which one?"), one("Which day?"));

        sessions.answer(id, "ada", "call-q", Answer.ofCard(": A\n: B",
                List.of(new Answer.Part(List.of("A"), null), new Answer.Part(List.of("B"), "or later"))));

        assertThat(ScriptedOrchestrator.SAID).last().isEqualTo("Which one?: A\nWhich day?: B, or later");
    }

    @Test
    void anAnswerThatCouldNotBeSentLeavesTheQuestionOpen() {
        String id = asked(one("Which one?"));
        TestPermissions.clear(jdbc);

        assertThatThrownBy(() -> sessions.answer(id, "ada", "call-q", picked("B"))).isInstanceOf(SessionService.Rejected.class);

        assertThat(store.openQuestions(id, "ada")).hasSize(1);
        assertThat(ScriptedOrchestrator.SAID).containsExactly("ask me");
    }

    @Test
    void theQuestionIsOnlyThePersonsWhoseTurnAskedIt() {
        String id = asked(one("Which one?"));

        assertThat(store.openQuestions(id, "bob")).isEmpty();
        assertThat(store.closeQuestion(id, "bob", "call-q", "A")).isFalse();
    }

    private List<String> said(String id, String person) {
        return store.entries(id, person, null, 50).stream().map(SessionStore.StoredEntry::entry)
                .filter(Entry.UserMessage.class::isInstance).map(e -> ((Entry.UserMessage) e).text()).toList();
    }

    @Test
    void theOthersInTheRoomReadNeitherTheAnswerNorTheQuestionItNames() {
        String room = room();
        asksDuringTheTurn(one("Which one?"));
        callInRoom(room, "ask me");

        sessions.answer(room, "ada", "call-q", picked("B"));

        assertThat(said(room, "ada")).containsExactlyInAnyOrder("ask me", "Which one?: B");
        assertThat(said(room, "bob")).containsExactly("ask me");
        String answering = store.latestTurn(room).orElseThrow();
        assertThat(roomStore.search("bob", List.of("Which one"), true, 10, 100)).isEmpty();

        sessions.share(room, "ada", answering);

        assertThat(store.entries(room, "bob", null, 50)).extracting(SessionStore.StoredEntry::entry)
                .as("the agent's answer is shared").anyMatch(Entry.AgentMessage.class::isInstance);
        assertThat(said(room, "bob")).as("what the person answered is not").containsExactly("ask me");

        callInRoom(room, "what is next: this or that?");
        assertThat(said(room, "bob")).as("other words are everyone's").hasSize(2);
    }

    @Test
    void anAnswerOpensNoTurnInARoomClosedToAgentsMeanwhile() {
        String room = room();
        asksDuringTheTurn(one("Which one?"));
        callInRoom(room, "ask me");
        rooms.agentAccess(room, "ada", false);

        assertThatThrownBy(() -> sessions.answer(room, "ada", "call-q", picked("B")))
                .isInstanceOfSatisfying(SessionService.Rejected.class, e -> assertThat(e.code()).isEqualTo("room.agentsClosed"));

        assertThat(ScriptedOrchestrator.SAID).as("only the turn before it was closed").hasSize(1);
        assertThat(store.openQuestions(room, "ada")).as("it can be answered when the room is open again").hasSize(1);
    }

    @Test
    void aTurnThatWasStartingWhenTheRoomWasClosedIsStopped() {
        String room = room();
        ScriptedOrchestrator.hangs = true;
        ScriptedOrchestrator.stops = true;
        ScriptedOrchestrator.afterOpen = session -> rooms.agentAccess(room, "ada", false);

        callInRoom(room, "how many are there?");

        assertThat(ScriptedOrchestrator.SAID).as("the call had passed before the room was closed").hasSize(1);
        assertThat(sessions.turnRunning(room)).isFalse();
    }
}
