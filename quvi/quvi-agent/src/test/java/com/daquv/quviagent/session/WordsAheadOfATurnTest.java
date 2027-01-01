package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.AttachedNote;
import com.daquv.quviagent.adapter.SayMode;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.WorkflowToken;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.relay.BuiltinTools;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.runtime.loop.EventSink;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.store.WorkflowLog;
import com.daquv.quviagent.workspace.Workspace;
import com.daquv.quviagent.workspace.WorkspaceExtracts;

/**
 * invariant — what holds for one turn only goes to the orchestrator ahead of the words that open it and leaves its instructions as
 * they were, so the session is not opened again for it; the conversation keeps only what the person typed.
 *
 * Rule: SBS-C7, AGH-C5, SHL-C25
 */
class WordsAheadOfATurnTest {

    private final List<String> recorded = new ArrayList<>();
    private final List<List<String>> recordedFiles = new ArrayList<>();

    @BeforeEach
    @AfterEach
    void clean() {
        ScriptedOrchestrator.reset();
    }

    @Test
    void whatATurnIsToldGoesAheadOfTheWords_andIsNotKeptAsThem() {
        OrchestratorBridge bridge = bridge(null, "[card A]\n", "", "[card B]\n");

        bridge.say(new UserInput("one", "ada"));
        bridge.say(new UserInput("two", "ada"));
        bridge.say(new UserInput("three", "ada"));

        assertThat(ScriptedOrchestrator.SAID).containsExactly("[card A]\none", "two", "[card B]\nthree");
        assertThat(recorded).containsExactly("one", "two", "three");
        assertThat(ScriptedOrchestrator.TOKENS).extracting(WorkflowToken::instructions).containsOnly("the rules");
    }

    @Test
    void whatTheWordsAnswerStandsRightBeforeThem_andIsNotKeptAsThem() {
        OrchestratorBridge bridge = bridge(null, "[card A]\n", "");

        bridge.say(new UserInput("one", "ada", null, null, null, true, null, "[answers]\n"));
        bridge.say(new UserInput("two", "ada"));

        assertThat(ScriptedOrchestrator.SAID).containsExactly("[card A]\n[answers]\none", "two");
        assertThat(recorded).containsExactly("one", "two");
    }

    @Test
    void itFollowsTheConversationHandedOver() {
        OrchestratorBridge bridge = bridge("[so far]\n", "[card A]\n", "");

        bridge.say(new UserInput("one", "ada"));
        bridge.say(new UserInput("two", "ada"));

        assertThat(ScriptedOrchestrator.SAID).containsExactly("[so far]\n[card A]\none", "two");
        assertThat(recorded).containsExactly("one", "two");
    }

    @Test
    void wordsThatWaitAreToldAsThePersonTypedThem() {
        ScriptedOrchestrator.Session inner = new ScriptedOrchestrator.Session("thread-1") {
            @Override
            public List<String> untakenWords() {
                return List.of("[so far]\n[card A]\none", "two");
            }
        };
        OrchestratorBridge bridge = over(inner, "[so far]\n", "[card A]\n");

        bridge.say(new UserInput("one", "ada"));

        assertThat(bridge.untakenWords()).containsExactly("one", "two");
    }

    @Test
    void wordsThatCarryWhatGoesAheadAreNotWithdrawn_soItIsNotLostWithThem() {
        List<String> withdrawn = new ArrayList<>();
        ScriptedOrchestrator.Session inner = new ScriptedOrchestrator.Session("thread-1") {
            @Override
            public List<String> untakenWords() {
                return List.of("[card A]\none", "two");
            }

            @Override
            public boolean withdraw(String text) {
                return withdrawn.add(text);
            }
        };
        OrchestratorBridge bridge = over(inner, null, "[card A]\n");
        bridge.say(new UserInput("one", "ada"));

        assertThat(bridge.withdraw("one")).isFalse();
        assertThat(bridge.withdraw("two")).isTrue();
        assertThat(withdrawn).containsExactly("two");
    }

    @Test
    void theScreenTheWordsWereSaidOnGoesWithWordsThatJoinToo_andIsNeitherKeptNorInTheWayOfWithdrawing() {
        List<String> waiting = new ArrayList<>();
        ScriptedOrchestrator.Session inner = new ScriptedOrchestrator.Session("thread-1") {
            @Override
            public SayMode say(UserInput input) {
                if (runningWorkflowId().isEmpty()) {
                    return super.say(input);
                }
                waiting.add(input.text());
                return SayMode.JOINED;
            }

            @Override
            public List<String> untakenWords() {
                return List.copyOf(waiting);
            }

            @Override
            public boolean withdraw(String text) {
                return waiting.remove(text);
            }
        };
        OrchestratorBridge bridge = over(inner, null, "[card A]\n");
        ScriptedOrchestrator.hangs = true;

        bridge.say(on("[board]\n", "one"));
        bridge.say(on("[map]\n", "two"));
        bridge.say(on("[map]\n", "three"));

        assertThat(ScriptedOrchestrator.SAID).containsExactly("[card A]\n[board]\none");
        assertThat(waiting).containsExactly("[map]\ntwo", "[map]\nthree");
        assertThat(bridge.untakenWords()).containsExactly("two", "three");
        assertThat(bridge.withdraw("three")).isTrue();
        assertThat(waiting).containsExactly("[map]\ntwo");
        inner.events.submit(new OrchestratorEvent.EntryCompleted(inner.runningWorkflowId().orElseThrow(),
                new Entry.UserMessage("u2", waiting.get(0), true)));
        assertThat(recorded).containsExactly("one", "two");
    }

    /** Claude Code and Codex: they hold the words of a running turn as the text they were given, and give that text back. */
    private static final class HoldsWords extends ScriptedOrchestrator.Session {
        final List<String> waiting = new ArrayList<>();

        HoldsWords() {
            super("thread-1");
        }

        @Override
        public SayMode say(UserInput input) {
            if (runningWorkflowId().isEmpty()) {
                return super.say(input);
            }
            waiting.add(input.text());
            return SayMode.JOINED;
        }

        @Override
        public List<String> untakenWords() {
            return List.copyOf(waiting);
        }

        @Override
        public boolean withdraw(String text) {
            return waiting.remove(text);
        }

        void takes(String text, boolean joined) {
            events.submit(new OrchestratorEvent.EntryCompleted(runningWorkflowId().orElseThrow(),
                    new Entry.UserMessage("u-" + recordedId++, text, joined)));
        }

        private int recordedId = 10;
    }

    private static UserInput with(String text, String... files) {
        return new UserInput(text, "ada", "en", List.of(files));
    }

    // incident — 2026-12-29: a picture sent while an answer ran reached the agent as words alone.
    @Test
    void filesSentWithWordsThatJoinReachTheOrchestratorAndStandUnderThoseWords() {
        HoldsWords inner = new HoldsWords();
        OrchestratorBridge bridge = over(inner, null, "[card A]\n");
        ScriptedOrchestrator.hangs = true;
        bridge.say(with("one", "first.csv"));

        assertThat(bridge.say(with("two", "shot.png"))).isEqualTo(SayMode.JOINED);
        bridge.say(with("two"));

        assertThat(inner.waiting.get(0)).startsWith("two").contains("\"shot.png\"");
        assertThat(bridge.untaken()).containsExactly(new AttachedNote.Words("two", List.of("shot.png")),
                new AttachedNote.Words("two", List.of()));
        inner.takes(inner.waiting.get(0), true);
        assertThat(recorded).containsExactly("one", "two");
        assertThat(recordedFiles).containsExactly(List.of("first.csv"), List.of("shot.png"));
    }

    @Test
    void wordsWithFilesAreWithdrawnByWhatThePersonTyped() {
        HoldsWords inner = new HoldsWords();
        OrchestratorBridge bridge = over(inner, null, "");
        ScriptedOrchestrator.hangs = true;
        bridge.say(with("one"));
        bridge.say(with("two", "shot.png"));
        bridge.say(with("three"));

        assertThat(bridge.withdraw("two")).isTrue();
        assertThat(bridge.untakenWords()).containsExactly("three");
    }

    @Test
    void aFileNoTextCouldBeDrawnFromIsToldWithTheWordsThatBroughtItToARunningTurn_andThoseAreNotWithdrawn() {
        HoldsWords inner = new HoldsWords();
        List<WorkspaceExtracts.Unreadable> untold = new ArrayList<>();
        OrchestratorBridge bridge = withFiles(inner, new OrchestratorBridge.TurnFiles() {
            @Override
            public List<Workspace.Entry> now() {
                return List.of();
            }

            @Override
            public List<WorkspaceExtracts.Unreadable> drawUploads() {
                return List.copyOf(untold);
            }

            @Override
            public void undrawnTold(List<WorkspaceExtracts.Unreadable> told) {
                untold.removeAll(told);
            }
        }, null, "");
        ScriptedOrchestrator.hangs = true;
        bridge.say(with("one"));
        untold.add(new WorkspaceExtracts.Unreadable("locked.pdf", "it is locked"));

        bridge.say(with("two", "locked.pdf"));
        bridge.say(with("three", "other.csv"));

        assertThat(inner.waiting.get(0)).startsWith("[No text could be drawn").contains("\nlocked.pdf: it is locked]\n\ntwo");
        assertThat(inner.waiting.get(1)).startsWith("three");
        assertThat(bridge.untakenWords()).containsExactly("two", "three");
        assertThat(bridge.withdraw("two")).isFalse();
        inner.takes(inner.waiting.get(0), true);
        assertThat(recorded).containsExactly("one", "two");
    }

    // A deploy between the sending and the taking: the agent that hears the echo is not the one that sent the words.
    @Test
    void filesStayWithWordsThatWaitedThroughARestartOfTheAgent() {
        HoldsWords inner = new HoldsWords();
        OrchestratorBridge before = over(inner, null, "");
        ScriptedOrchestrator.hangs = true;
        before.say(with("one"));
        before.say(with("two", "shot.png"));
        recorded.clear();
        recordedFiles.clear();

        HoldsWords left = new HoldsWords();
        left.waiting.addAll(inner.waiting);
        OrchestratorBridge after = over(left, null, "");
        assertThat(after.untaken()).containsExactly(new AttachedNote.Words("two", List.of("shot.png")));
        after.say(new UserInput(left.waiting.remove(0), "ada"));

        assertThat(recorded).containsExactly("two");
        assertThat(recordedFiles).containsExactly(List.of("shot.png"));
    }

    private static UserInput on(String screen, String text) {
        return new UserInput(text, "ada", null, null, null, true, null, null, false, screen);
    }

    private OrchestratorBridge bridge(String handover, String... preambles) {
        return over(new ScriptedOrchestrator.Session("thread-1"), handover, preambles);
    }

    private OrchestratorBridge over(ScriptedOrchestrator.Session inner, String handover, String... preambles) {
        return withFiles(inner, List::of, handover, preambles);
    }

    private OrchestratorBridge withFiles(ScriptedOrchestrator.Session inner, OrchestratorBridge.TurnFiles files, String handover,
                                         String... preambles) {
        SessionStore store = mock(SessionStore.class);
        when(store.beginWorkflow(anyString(), anyString(), anyString(), any(EventSink.class))).thenAnswer(call -> {
            WorkflowLog log = mock(WorkflowLog.class);
            doAnswer(emit -> {
                if (emit.getArgument(0) instanceof OrchestratorEvent.EntryCompleted done
                        && done.entry() instanceof Entry.UserMessage said) {
                    recorded.add(said.text());
                    recordedFiles.add(said.attachments().stream().map(Entry.Attached::name).toList());
                }
                return null;
            }).when(log).emit(any());
            return log;
        });
        Iterator<String> next = List.of(preambles).iterator();
        return new OrchestratorBridge(inner, store, "c-1", "ada", new Relay(), person -> null,
                () -> { }, List::of, files, (person, gate, control, appScreen) -> tools(next), handover,
                OrchestratorBridge.FollowUps.NONE, "claude");
    }

    private static BuiltinTools tools(Iterator<String> preambles) {
        return new BuiltinTools() {
            @Override
            public String instructions() {
                return "the rules";
            }

            @Override
            public String preamble() {
                return preambles.next();
            }

            @Override
            public List<McpToolSpec> specs() {
                return List.of();
            }

            @Override
            public boolean offers(String name) {
                return false;
            }

            @Override
            public String call(String toolCallId, String name, Map<String, Object> arguments) {
                throw new IllegalStateException(name);
            }
        };
    }
}
