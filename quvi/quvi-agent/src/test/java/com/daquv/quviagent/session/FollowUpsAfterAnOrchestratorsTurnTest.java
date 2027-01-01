package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.runtime.loop.EventSink;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.store.WorkflowLog;

/**
 * invariant — a turn Claude Code or Codex answered is followed by the questions to ask next, as one of the self-run loop is:
 * recorded on that turn, not when the person turned them off, and not once they have already said something else.
 *
 * Rule: FQ-I9
 */
class FollowUpsAfterAnOrchestratorsTurnTest {

    private final List<OrchestratorEvent> recorded = new ArrayList<>();
    private final List<String> asked = new ArrayList<>();
    private final List<List<String>> seenStyleSamples = new ArrayList<>();
    private final List<Consumer<List<String>>> waiting = new ArrayList<>();

    // ScriptedOrchestrator's scripts are static: a class that ran before this one in the same JVM leaves its own.
    @BeforeEach
    void noScriptLeftBehind() {
        ScriptedOrchestrator.reset();
    }

    private OrchestratorBridge bridge() {
        SessionStore store = mock(SessionStore.class);
        when(store.beginWorkflow(anyString(), anyString(), anyString(), any(EventSink.class))).thenAnswer(call -> {
            WorkflowLog log = mock(WorkflowLog.class);
            doAnswer(emit -> recorded.add(emit.getArgument(0))).when(log).emit(any());
            return log;
        });
        return new OrchestratorBridge(new ScriptedOrchestrator.Session("thread-1"), store, "c-1", "ada", new Relay(),
                person -> null, () -> { }, List::of, List::of, OrchestratorBridge.BuiltinsFactory.NONE, null,
                (question, answer, styleSamples, language, workflowId, recorder, then) -> {
                    asked.add(question + " / " + answer);
                    seenStyleSamples.add(styleSamples);
                    waiting.add(then);
                }, "claude");
    }

    private List<Entry.FollowUps> shown() {
        return recorded.stream().filter(OrchestratorEvent.EntryCompleted.class::isInstance)
                .map(e -> ((OrchestratorEvent.EntryCompleted) e).entry()).filter(Entry.FollowUps.class::isInstance)
                .map(Entry.FollowUps.class::cast).toList();
    }

    @Test
    void theQuestionsAreMadeFromTheTurnsQuestionAndAnswerAndRecordedOnIt() {
        bridge().say(new UserInput("sales?", "ada"));
        assertThat(asked).containsExactly("sales? / an answer");

        waiting.get(0).accept(List.of("by region?"));

        assertThat(shown()).singleElement().extracting(Entry.FollowUps::questions).isEqualTo(List.of("by region?"));
    }

    @Test
    void aPersonWhoTurnedThemOffIsAskedNothing() {
        bridge().say(new UserInput("sales?", "ada", null, List.of(), null, false));

        assertThat(asked).isEmpty();
    }

    @Test
    void theOnesThatComeAfterThePersonSaidSomethingElseAreDropped() {
        OrchestratorBridge bridge = bridge();
        bridge.say(new UserInput("sales?", "ada"));
        bridge.say(new UserInput("never mind", "ada"));

        waiting.get(0).accept(List.of("by region?"));

        assertThat(shown()).isEmpty();
    }

    @Test
    void recentDirectUserUtterancesArePassedAsStyleSamplesExcludingAutomatedOnes() {
        OrchestratorBridge bridge = bridge();
        bridge.say(new UserInput("이거 표로 정리해줘", "ada"));
        bridge.say(new UserInput("맡긴 작업에서 온 소식 1건입니다.\n<session-data>done</session-data>", "ada"));
        bridge.say(new UserInput("작년 거랑 비교해봐", "ada"));

        assertThat(seenStyleSamples).hasSize(3);
        assertThat(seenStyleSamples.get(2)).containsExactly("이거 표로 정리해줘", "작년 거랑 비교해봐");
    }

    @Test
    void onlyTheWordsOfThePersonAskedForAreTheirStyleSamples() {
        OrchestratorBridge bridge = bridge();
        bridge.say(new UserInput("이거 표로 정리해줘", "ada"));
        bridge.say(new UserInput("지역별 매출을 보여 주십시오.", "bob"));
        bridge.say(new UserInput("작년 거랑 비교해봐", "ada"));

        assertThat(seenStyleSamples.get(1)).containsExactly("지역별 매출을 보여 주십시오.");
        assertThat(seenStyleSamples.get(2)).containsExactly("이거 표로 정리해줘", "작년 거랑 비교해봐");
    }
}
