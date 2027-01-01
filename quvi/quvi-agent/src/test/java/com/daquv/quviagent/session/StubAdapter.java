package com.daquv.quviagent.session;

import java.util.List;
import java.util.Optional;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Flow;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.daquv.quviagent.adapter.Answer;
import com.daquv.quviagent.adapter.AttachedNote;
import com.daquv.quviagent.adapter.Capabilities;
import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.adapter.OrchestratorAdapter;
import com.daquv.quviagent.adapter.OrchestratorSession;
import com.daquv.quviagent.adapter.SayMode;
import com.daquv.quviagent.adapter.StopCause;
import com.daquv.quviagent.adapter.WorkflowBusyException;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.store.WorkflowLog;

/**
 * 시험용 어댑터 — 실제 저장소(항목 로그·피드)에 한 턴을 단계별로 쓴다. 사람의 말을 받으면 턴을 열고 사용자 말 → 말 시작 → 조각 둘 → 말
 * 완료 → 턴 끝 순서로 내되, 시험이 {@link #step()} 으로 허락할 때만 다음 단계로 간다.
 */
final class StubAdapter implements OrchestratorAdapter {

    private static final long WAIT_SECONDS = 20;
    private static final int MORE_STEPS_THAN_ALL_TURNS_TAKE = 10_000;

    private final SessionStore store;
    private final Semaphore steps = new Semaphore(0);
    private final AtomicInteger workflows = new AtomicInteger();
    private final Queue<Thread> turns = new ConcurrentLinkedQueue<>();
    /** null 이 아니면 턴마다 사람의 말 뒤에 이 도구 호출을 낸다(시작·끝, 허락을 기다리지 않는다). */
    volatile Entry.ToolCall toolCall;
    /** null 이 아니면 도는 턴이 이 id 의 답(질문·Canvas 요청)을 한 번 기다린다. */
    volatile String waitingFor;
    /** 하나만 끊으라고 받은 도구 호출의 id. */
    final List<String> stoppedTools = new CopyOnWriteArrayList<>();
    final List<StopCause> stopCauses = new CopyOnWriteArrayList<>();
    /** false 면 도구 하나를 끊지 못하는 오케스트레이터처럼 답한다. */
    volatile boolean toolStopSupported = true;
    /** 세션을 연 요청들 — 열린 순서대로. */
    final List<OpenRequest> opened = new CopyOnWriteArrayList<>();
    /** 턴을 연 말들 — 에이전트에게만 보일 글({@link UserInput#ahead})을 앞에 단 채. */
    final List<String> asked = new CopyOnWriteArrayList<>();

    StubAdapter(SessionStore store) {
        this.store = store;
    }

    /** 턴을 한 단계 더 나아가게 한다. */
    void step(int count) {
        steps.release(count);
    }

    void step() {
        step(1);
    }

    /** 보탠 말을 첫 걸음 뒤에 받아 대화에 세운다 — 아니면 턴이 끝나며 버린다. */
    volatile boolean takesJoinedWords;
    /** 도는 일을 백그라운드로 옮겨 같은 턴이 말을 받는다. */
    volatile boolean yields;

    /**
     * 이전 시험이 남긴 턴을 끝까지 보내고 남은 허락을 버린다 — 다음 시험의 턴이 허락 없이 끝나지 않고, 남은 턴이 다음 시험의 허락을
     * 가져가지 않게.
     */
    void drain() {
        steps.release(MORE_STEPS_THAN_ALL_TURNS_TAKE);
        for (Thread turn = turns.poll(); turn != null; turn = turns.poll()) {
            try {
                turn.join(TimeUnit.SECONDS.toMillis(WAIT_SECONDS));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
            if (turn.isAlive()) {
                throw new IllegalStateException("a turn of the test before did not end");
            }
        }
        steps.drainPermits();
        stopCauses.clear();
        takesJoinedWords = false;
        yields = false;
    }

    @Override
    public String id() {
        return "nativeloop";
    }

    // 저장소에 쓰고 모델 기록을 갖지 않는다 — 질문 고치기를 받는 어댑터로 선다.
    @Override
    public boolean rebuildsHistory() {
        return true;
    }

    @Override
    public Capabilities capabilities() {
        return new Capabilities(true, true, true, true, true, false, true, true, false, false, "interpreter");
    }

    @Override
    public OrchestratorSession open(OpenRequest request) {
        opened.add(request);
        SessionStore.Opened opened = store.open(request.sessionId(), request.orchestratorSessionId().orElse(null),
                id(), request.owner());
        return new StubSession(request.sessionId(), opened.orchestratorSessionId());
    }

    private final class StubSession implements OrchestratorSession {

        private final String sessionId;
        private final String orchestratorSessionId;
        private volatile String runningWorkflow;
        private volatile String runningInitiator;
        private volatile boolean interrupted;
        private volatile WorkflowLog log;
        private final List<AttachedNote.Words> untaken = new CopyOnWriteArrayList<>();

        StubSession(String sessionId, String orchestratorSessionId) {
            this.sessionId = sessionId;
            this.orchestratorSessionId = orchestratorSessionId;
        }

        @Override
        public String orchestratorSessionId() {
            return orchestratorSessionId;
        }

        @Override
        public Optional<String> runningWorkflowId() {
            return Optional.ofNullable(runningWorkflow);
        }

        @Override
        public Optional<String> runningInitiator() {
            return Optional.ofNullable(runningInitiator);
        }

        @Override
        public List<String> untakenWords() {
            return untaken.stream().map(AttachedNote.Words::text).toList();
        }

        @Override
        public List<AttachedNote.Words> untaken() {
            return List.copyOf(untaken);
        }

        @Override
        public boolean canWithdraw() {
            return true;
        }

        @Override
        public boolean withdraw(String text) {
            int at = untakenWords().lastIndexOf(text);
            if (at < 0) {
                return false;
            }
            untaken.remove(at);
            log.emit(new OrchestratorEvent.UntakenChanged(runningWorkflow));
            return true;
        }

        @Override
        public synchronized SayMode say(UserInput input) {
            if (runningWorkflow != null) {
                if (input.speaker() != null && !input.speaker().equals(runningInitiator)) {
                    throw new WorkflowBusyException();
                }
                untaken.add(new AttachedNote.Words(input.text(), input.attachments()));
                log.emit(new OrchestratorEvent.UntakenChanged(runningWorkflow));
                return SayMode.JOINED;
            }
            asked.add(input.ahead() + input.screen() + input.text());
            String workflowId = "turn-" + workflows.incrementAndGet();
            interrupted = false;
            runningWorkflow = workflowId;
            runningInitiator = input.speaker();
            log = store.beginWorkflow(sessionId, workflowId, input.speaker(), e -> {
            });
            Thread thread = new Thread(() -> run(workflowId, input.text()), "stub-turn");
            thread.setDaemon(true);
            turns.add(thread);
            thread.start();
            return SayMode.STARTED;
        }

        private void run(String workflowId, String text) {
            log.emit(new OrchestratorEvent.WorkflowStarted(workflowId));
            log.emit(new OrchestratorEvent.EntryCompleted(workflowId, new Entry.UserMessage("u-" + workflowId, text, false)));
            Entry.ToolCall call = toolCall;
            if (call != null) {
                log.emit(new OrchestratorEvent.EntryStarted(workflowId, new Entry.ToolCall(call.id(), call.name(),
                        call.arguments(), "running", null, call.startedAt(), null, null, null)));
                log.emit(new OrchestratorEvent.EntryCompleted(workflowId, call));
            }
            log.emit(new OrchestratorEvent.EntryStarted(workflowId, new Entry.AgentMessage("a-" + workflowId, "")));
            await();
            for (AttachedNote.Words joined : takesJoinedWords ? List.copyOf(untaken) : List.<AttachedNote.Words>of()) {
                untaken.remove(joined);
                log.emit(new OrchestratorEvent.EntryCompleted(workflowId,
                        new Entry.UserMessage("j-" + UUID.randomUUID(), joined.text(), true, null,
                                joined.attachments().stream().map(n -> new Entry.Attached(n, null)).toList())));
            }
            if (!interrupted) {
                log.emit(new OrchestratorEvent.MessageDelta(workflowId, "a-" + workflowId, "Three "));
                log.emit(new OrchestratorEvent.MessageDelta(workflowId, "a-" + workflowId, "tables."));
                await();
            }
            if (!interrupted) {
                log.emit(new OrchestratorEvent.EntryCompleted(workflowId, new Entry.AgentMessage("a-" + workflowId,
                        "Three tables.")));
                await();
            }
            runningWorkflow = null;
            runningInitiator = null;
            untaken.clear();
            log.emit(new OrchestratorEvent.WorkflowCompleted(workflowId,
                    interrupted ? WorkflowStatus.INTERRUPTED : WorkflowStatus.COMPLETED, null));
        }

        private void await() {
            if (interrupted) {
                return;
            }
            try {
                if (!steps.tryAcquire(WAIT_SECONDS, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("the test did not release the turn");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        @Override
        public synchronized void answer(String questionId, Answer answer) {
            if (runningWorkflow == null || !questionId.equals(waitingFor)) {
                throw new IllegalArgumentException("no question");
            }
            waitingFor = null;
        }

        // 도는 턴이 다음 단계에서 멈춘 턴으로 끝난다 — 허락을 기다리지 않는다.
        @Override
        public void interrupt() {
            if (runningWorkflow != null) {
                interrupted = true;
                steps.release(1);
            }
        }

        @Override
        public void interrupt(StopCause cause) {
            stopCauses.add(cause);
            interrupt();
        }

        @Override
        public boolean yieldToWords() {
            return yields;
        }

        @Override
        public boolean interruptTool(String toolCallId) {
            if (!toolStopSupported) {
                throw new UnsupportedOperationException("no per-tool stop");
            }
            stoppedTools.add(toolCallId);
            return true;
        }

        @Override
        public Flow.Publisher<OrchestratorEvent> events() {
            return subscriber -> {
            };
        }

        @Override
        public void close() {
        }
    }
}
