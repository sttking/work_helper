package com.daquv.quviagent.runtime.loop;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;

import com.daquv.quviagent.adapter.Answer;
import com.daquv.quviagent.adapter.StopCause;
import com.daquv.quviagent.adapter.UserQuestion;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.llm.common.LlmAbortScope;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.relay.GateWorkflow;
import com.daquv.quviagent.runtime.tool.UserQuestions;
import com.daquv.quviagent.support.PersonWait;
import com.daquv.quviagent.support.ThreadContextSnapshot;

/**
 * 도는 턴 하나의 취소와 질문 대기. 인스턴스는 턴 단위다.
 *
 * <p>계약: {@link #cancel()} 는 어느 스레드에서든 부른다 — 진행 중인 LLM HTTP 호출을 끊고, 대기 중인 질문을 풀고, 루프
 * 스레드를 interrupt 해 막힌 도구 호출도 깨운다. 취소는 되돌릴 수 없다. 루프 스레드는 턴을 끝낼 때 {@link #detach()} 로
 * interrupt 표시를 걷는다.
 *
 * <p>서브에이전트의 제어({@link #forChild})는 부모에 매인다: 부모가 취소되면 자식도 취소되고, 자식의 질문은 부모의 질문 대기로
 * 올라가 부모 대화의 {@code answer} 로 풀린다.
 */
public final class WorkflowControl implements GateWorkflow {

    private final String workflowId;
    private final EventSink sink;
    private final LlmAbortScope abortScope = new LlmAbortScope();
    private final Map<String, Waiting> pending = new ConcurrentHashMap<>();
    private final Map<String, BooleanSupplier> runningTools = new ConcurrentHashMap<>();
    private final Map<String, Runnable> abandonHooks = new ConcurrentHashMap<>();
    private final WorkflowControl parent;
    private final String taskId;
    private final List<WorkflowControl> children = new CopyOnWriteArrayList<>();
    private final Set<String> forwarded = ConcurrentHashMap.newKeySet();
    private final Map<String, String> modelNotes = new ConcurrentHashMap<>();
    private final List<LlmMessage> followUps = new CopyOnWriteArrayList<>();
    private volatile boolean leftQuestionOpen;
    private volatile boolean cancelled;
    private volatile StopCause stopCause = StopCause.UNKNOWN;
    private Thread loopThread;

    /** @param question 사람에게 물은 질문. 화면의 답을 기다리는 것({@link #awaitScreen})이면 null */
    private record Waiting(CompletableFuture<Answer> answer, Entry.Question question) {
    }

    public WorkflowControl(String workflowId, EventSink sink) {
        this(workflowId, sink, null, null);
    }

    private WorkflowControl(String workflowId, EventSink sink, WorkflowControl parent, String taskId) {
        this.workflowId = workflowId;
        this.sink = sink;
        this.parent = parent;
        this.taskId = taskId;
    }

    /**
     * 서브에이전트 {@code taskId} 의 제어. 턴 id 는 부모와 같고 {@code childSink} 가 자식의 이벤트를 받는다. 부모가 이미
     * 취소됐으면 돌려주기 전에 취소돼 있다.
     */
    public WorkflowControl forChild(String taskId, EventSink childSink) {
        WorkflowControl child = new WorkflowControl(workflowId, childSink, this, taskId);
        children.add(child);
        if (cancelled) {
            child.cancel(stopCause);
        }
        return child;
    }

    /** 부모가 이 자식을 더 쫓지 않게 한다 — 자식이 끝났을 때 부른다. */
    public void leaveParent() {
        if (parent != null) {
            parent.children.remove(this);
        }
    }

    /** 서브에이전트의 제어인가 — 그 호출의 결과는 사람이 아니라 부모가 읽는다. */
    public boolean isChild() {
        return parent != null;
    }

    @Override
    public String workflowId() {
        return workflowId;
    }

    @Override
    public void emit(OrchestratorEvent event) {
        sink.emit(event);
    }

    /**
     * 이 iteration 의 도구 결과가 다 붙은 뒤 대화에 실을 user 메시지 — Bash 의 {@code view} 가 연 그림이나 MCP 도구 결과의 그림. 글만 받는 provider 가 있어
     * 그림은 도구 결과에 싣지 않는다.
     */
    public void addFollowUp(LlmMessage message) {
        followUps.add(message);
    }

    /** 쌓인 follow-up 을 꺼낸다 — 도구 결과를 다 붙인 루프가 부른다. */
    public List<LlmMessage> drainFollowUps() {
        if (followUps.isEmpty()) {
            return List.of();
        }
        List<LlmMessage> out = List.copyOf(followUps);
        followUps.removeAll(out);
        return out;
    }

    /** 이 도구 호출 앞에 모델이 쓴 글을 기억한다 — 쓰기 확인이 모델의 설명으로 따로 싣는다. */
    public void noteModelText(String toolCallId, String text) {
        if (toolCallId != null && text != null && !text.isBlank()) {
            modelNotes.put(toolCallId, text.strip());
        }
    }

    @Override
    public String modelNote(String toolCallId) {
        return toolCallId == null ? null : modelNotes.get(toolCallId);
    }

    public LlmAbortScope abortScope() {
        return abortScope;
    }

    @Override
    public boolean isCancelled() {
        return cancelled;
    }

    @Override
    public StopCause stopCause() {
        return stopCause;
    }

    /** 루프를 도는 스레드를 등록한다 — {@link #cancel()} 이 이 스레드를 interrupt 한다. */
    public synchronized void attach() {
        loopThread = Thread.currentThread();
        if (cancelled) {
            loopThread.interrupt();
        }
    }

    /** 루프 스레드 등록을 풀고 interrupt 표시를 걷는다 — 풀 스레드가 다음 일에 표시를 들고 가지 않게. */
    public synchronized void detach() {
        loopThread = null;
        Thread.interrupted();
    }

    public void cancel() {
        cancel(StopCause.UNKNOWN);
    }

    /** {@link #cancel()} 과 같고 까닭을 남긴다 — 먼저 온 취소의 까닭이 선다. */
    public void cancel(StopCause cause) {
        synchronized (this) {
            if (cancelled) {
                return;
            }
            stopCause = cause;
            cancelled = true;
            if (loopThread != null) {
                loopThread.interrupt();
            }
        }
        abortScope.abort();
        pending.values().forEach(w -> w.answer().complete(null));
        forwarded.forEach(id -> parent.dropQuestion(id));
        children.forEach(child -> child.cancel(cause));
    }

    /**
     * 질문 항목을 내고 답이 올 때까지 이 스레드를 멈춘다. {@code questions} 는 {@link UserQuestions#invalidReason} 를 통과한
     * 것이다.
     *
     * @return 사람의 답, 또는 답 없이 카드를 열어 두고 풀렸다는 표({@link Answer#notYet}). 턴이 취소돼 풀렸으면 null
     */
    public Answer ask(String questionId, List<UserQuestion> questions) {
        if (parent != null) {
            // 자식의 질문은 부모 대화의 질문이다 — 자식끼리 id 가 겹치지 않게 task id 를 앞에 붙인다.
            String id = taskId + ":" + questionId;
            forwarded.add(id);
            try {
                return parent.await(id, questions, this);
            } finally {
                forwarded.remove(id);
            }
        }
        return await(questionId, questions, this);
    }

    private void dropQuestion(String questionId) {
        Waiting waiting = pending.remove(questionId);
        if (waiting != null) {
            waiting.answer().complete(null);
        }
    }

    private Answer await(String questionId, List<UserQuestion> questions, WorkflowControl asker) {
        if (cancelled || asker.cancelled) {
            return null;
        }
        // 선택지 칸(options)은 구조를 읽지 못하는 쪽을 위한 것이라 질문이 하나일 때만 싣는다.
        List<String> options = questions.size() == 1
                ? questions.get(0).options().stream().map(UserQuestion.Option::label).toList() : List.of();
        Entry.Question entry = new Entry.Question(questionId, UserQuestions.renderText(questions), options, true,
                List.copyOf(questions), null);
        CompletableFuture<Answer> waiting = new CompletableFuture<>();
        pending.put(questionId, new Waiting(waiting, entry));
        // 취소가 등록 직전에 지나갔으면 아무도 이 대기를 풀지 않는다 — 등록한 뒤 한 번 더 본다.
        if (cancelled || asker.cancelled) {
            pending.remove(questionId);
            return null;
        }
        sink.emit(new OrchestratorEvent.EntryStarted(workflowId, entry));
        try (ThreadContextSnapshot.Binding person = PersonWait.started()) {
            Answer answer = waiting.get();
            // 열어 둔 카드는 leaveOpen 이 이미 그렇게 냈다. 답 없이 풀렸으면(턴 취소) 답 없는 카드로 끝낸다 — 끝을 기록해야 그 질문이
            // 확인할 메시지에서 빠진다.
            if (answer == null || !answer.notYet()) {
                sink.emit(new OrchestratorEvent.EntryCompleted(workflowId,
                        answer == null ? entry : entry.answered(answer.asToolResult())));
            }
            return answer;
        } catch (InterruptedException e) {
            // 취소가 루프 스레드를 interrupt 해 깨웠다 — 표시를 되돌리기 전에 기록한다(표시가 선 채로는 저장이 끊길 수 있다).
            sink.emit(new OrchestratorEvent.EntryCompleted(workflowId, entry));
            Thread.currentThread().interrupt();
            return null;
        } catch (ExecutionException e) {
            sink.emit(new OrchestratorEvent.EntryCompleted(workflowId, entry));
            return null;
        } finally {
            pending.remove(questionId);
        }
    }

    /**
     * {@code entry} 를 내고 사람의 화면이 그 id 로 답하기를 기다린다 — 답은 질문과 같은 {@link #answer} 로 온다. 답이 오거나
     * 시간이 지나면 같은 Node 를 끝난 것으로 다시 낸다(늦게 온 화면이 그 요청을 실행하지 않게).
     *
     * <p>계약: 부모의 제어에서만 부른다 — 자식(서브에이전트)에는 화면에 닿는 도구를 내지 않는다.
     *
     * @return 화면이 준 글. 취소됐거나 {@code timeoutMs} 안에 답이 없으면 null
     */
    public String awaitScreen(Entry.Node entry, long timeoutMs) {
        if (cancelled || parent != null) {
            return null;
        }
        CompletableFuture<Answer> waiting = new CompletableFuture<>();
        pending.put(entry.id(), new Waiting(waiting, null));
        if (cancelled) {
            pending.remove(entry.id());
            return null;
        }
        sink.emit(new OrchestratorEvent.EntryStarted(workflowId, entry));
        try {
            Answer answer = waiting.get(timeoutMs, TimeUnit.MILLISECONDS);
            if (answer != null) {
                sink.emit(new OrchestratorEvent.EntryCompleted(workflowId, entry));
            }
            return answer == null ? null : answer.text() == null ? "" : answer.text();
        } catch (TimeoutException e) {
            sink.emit(new OrchestratorEvent.EntryCompleted(workflowId, entry));
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (ExecutionException e) {
            return null;
        } finally {
            pending.remove(entry.id());
        }
    }

    /** 대기 중인 질문에 답을 준다. 그런 질문이 없으면 false. */
    public boolean answer(String questionId, Answer answer) {
        Waiting waiting = pending.remove(questionId);
        if (waiting == null) {
            return false;
        }
        waiting.answer().complete(answer);
        return true;
    }

    /** {@link ToolSupervisor} 가 도구 호출 하나를 등록한다. {@code stopper} 는 끊는 데 이겼으면 true 를 돌려준다. */
    void trackTool(String toolCallId, BooleanSupplier stopper) {
        runningTools.put(toolCallId, stopper);
    }

    void untrackTool(String toolCallId) {
        runningTools.remove(toolCallId);
    }

    /**
     * 이 도구 호출이 끝나기 전에 놓이면(사람이 끊음·제한 시간) {@code hook} 이 한 번 불린다 — 호출이 일으킨 일(서브에이전트 루프)을
     * 같이 세우려고 쓴다. 호출이 끝나면 {@link #clearAbandonHook} 로 거둔다.
     */
    public void onToolAbandoned(String toolCallId, Runnable hook) {
        abandonHooks.put(toolCallId, hook);
    }

    public void clearAbandonHook(String toolCallId) {
        abandonHooks.remove(toolCallId);
    }

    void abandonTool(String toolCallId) {
        Runnable hook = abandonHooks.remove(toolCallId);
        if (hook != null) {
            hook.run();
        }
    }

    /** 돌고 있는 도구 호출 하나를 끊는다 — 서브에이전트가 부른 것도 찾는다. 그런 호출이 없거나 이미 끝났으면 false. */
    public boolean stopTool(String toolCallId) {
        BooleanSupplier stopper = runningTools.get(toolCallId);
        if (stopper != null) {
            return stopper.getAsBoolean();
        }
        for (WorkflowControl child : children) {
            if (child.stopTool(toolCallId)) {
                return true;
            }
        }
        return false;
    }

    /** 사람이 카드에 답하지 않고 말을 했다 — 대기 중인 질문을 모두 답 없이 열어 두고 턴을 잇는다. */
    public void leaveOpen() {
        for (Map.Entry<String, Waiting> e : pending.entrySet()) {
            Entry.Question question = e.getValue().question();
            if (question == null || !pending.remove(e.getKey(), e.getValue())) {
                continue;
            }
            leftQuestionOpen = true;
            sink.emit(new OrchestratorEvent.EntryCompleted(workflowId, question.leftOpen()));
            e.getValue().answer().complete(Answer.leftOpen());
        }
    }

    /** 이 턴이 {@link #leaveOpen} 으로 열어 둔 질문이 있는가. */
    public boolean leftQuestionOpen() {
        return leftQuestionOpen;
    }

    public boolean isWaitingFor(String questionId) {
        return pending.containsKey(questionId);
    }
}
