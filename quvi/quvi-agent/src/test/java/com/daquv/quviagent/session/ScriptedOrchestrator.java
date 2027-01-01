package com.daquv.quviagent.session;

import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Flow;
import java.util.concurrent.SubmissionPublisher;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import com.daquv.quviagent.adapter.Answer;
import com.daquv.quviagent.adapter.Capabilities;
import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.adapter.OrchestratorAdapter;
import com.daquv.quviagent.adapter.OrchestratorSession;
import com.daquv.quviagent.adapter.SayMode;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.WorkflowToken;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;

/** An orchestrator that keeps its own session id and plays one scripted turn per {@code say}: the way Claude Code or Codex would. */
final class ScriptedOrchestrator implements OrchestratorAdapter {

    static final List<OpenRequest> OPENED = new CopyOnWriteArrayList<>();
    static final List<WorkflowToken> TOKENS = new CopyOnWriteArrayList<>();
    /** The words each turn was given, as the orchestrator received them. */
    static final List<String> SAID = new CopyOnWriteArrayList<>();
    /** The turns end failed before the orchestrator says anything. */
    static volatile boolean silent;
    /** The turns begin and never end, whatever is asked of them. */
    static volatile boolean hangs;
    /** An interrupt ends the running turn. */
    static volatile boolean stops;
    static volatile Consumer<Session> afterOpen = s -> { };
    /** Runs in the middle of every turn, with the relay token that turn was given — what the orchestrator would do with its tools. */
    static volatile Consumer<WorkflowToken> duringTurn = t -> { };
    /** The sessions cannot put the instructions in a slot of their own. */
    static volatile boolean deafToInstructions;
    /** The record a session is asked to go on with is not there. */
    static volatile boolean recordMissing;

    // 한 대화를 다른 세션으로 다시 열어도 턴의 id 는 겹치지 않는다.
    private static final AtomicInteger TURN = new AtomicInteger();

    private final String id;

    ScriptedOrchestrator(String id) {
        this.id = id;
    }

    static void reset() {
        OPENED.clear();
        TOKENS.clear();
        SAID.clear();
        silent = false;
        hangs = false;
        stops = false;
        deafToInstructions = false;
        recordMissing = false;
        afterOpen = s -> { };
        duringTurn = t -> { };
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public boolean keepsOwnSessionId() {
        return true;
    }

    @Override
    public Capabilities capabilities() {
        return new Capabilities(true, true, true, false, false, false, false, false, false, false, null);
    }

    @Override
    public OrchestratorSession open(OpenRequest request) {
        OPENED.add(request);
        Session session = new Session(request.orchestratorSessionId().orElse("thread-" + request.sessionId()));
        afterOpen.accept(session);
        return session;
    }

    /** A turn: started, the person's words, an answer, completed — on the thread that calls {@code say}. */
    static class Session implements OrchestratorSession {
        final SubmissionPublisher<OrchestratorEvent> events = new SubmissionPublisher<>(Runnable::run, 64);
        private final String record;
        private volatile String running;
        private int turns;
        volatile boolean closed;
        volatile boolean background;
        /** The process ended: the session takes no more words. */
        volatile boolean gone;
        /** The model the session was last told to answer with; null when none was named. */
        volatile String model;

        Session(String record) {
            this.record = record;
        }

        @Override
        public String orchestratorSessionId() {
            return record;
        }

        public boolean recordMissing() {
            return recordMissing;
        }

        @Override
        public boolean takesInstructions() {
            return !deafToInstructions;
        }

        @Override
        public SayMode say(UserInput input) {
            if (gone) {
                throw new IllegalStateException("the channel is gone");
            }
            String workflow = "wf-" + record.substring(Math.max(0, record.length() - 12)) + "-t" + TURN.incrementAndGet();
            ++turns;
            running = workflow;
            SAID.add(input.text());
            events.submit(new OrchestratorEvent.WorkflowStarted(workflow));
            // 사람의 말은 실제 어댑터처럼 도구보다 먼저 선다.
            events.submit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.UserMessage("u" + turns, input.text(), false)));
            if (hangs) {
                return SayMode.STARTED;
            }
            if (silent) {
                running = null;
                events.submit(new OrchestratorEvent.WorkflowCompleted(workflow, WorkflowStatus.FAILED, "no answer"));
                return SayMode.STARTED;
            }
            if (!TOKENS.isEmpty()) {
                duringTurn.accept(TOKENS.get(TOKENS.size() - 1));
            }
            events.submit(new OrchestratorEvent.EntryCompleted(workflow, new Entry.AgentMessage("a" + turns, "an answer")));
            running = null;
            events.submit(new OrchestratorEvent.WorkflowCompleted(workflow, WorkflowStatus.COMPLETED, null));
            return SayMode.STARTED;
        }

        /** The orchestrator runs a turn no words opened; null when it has ended. */
        void runsByItself(String workflow) {
            running = workflow;
        }

        @Override
        public Optional<String> runningWorkflowId() {
            return Optional.ofNullable(running);
        }

        @Override
        public OptionalLong lastHeardNanos() {
            return hangs ? OptionalLong.of(System.nanoTime()) : OptionalLong.empty();
        }

        @Override
        public void answer(String questionId, Answer answer) {
            throw new IllegalArgumentException("no waiting question: " + questionId);
        }

        @Override
        public boolean hasBackgroundWork() {
            return background && !closed;
        }

        @Override
        public boolean gone() {
            return gone;
        }

        @Override
        public void interrupt() {
            String workflow = running;
            if (stops && workflow != null) {
                running = null;
                events.submit(new OrchestratorEvent.WorkflowCompleted(workflow, WorkflowStatus.INTERRUPTED, null));
            }
        }

        @Override
        public void useModel(String model) {
            this.model = model;
        }

        @Override
        public void refreshTurnCredentials(WorkflowToken token) {
            TOKENS.add(token);
        }

        @Override
        public Flow.Publisher<OrchestratorEvent> events() {
            return events;
        }

        @Override
        public void close() {
            closed = true;
        }
    }
}
