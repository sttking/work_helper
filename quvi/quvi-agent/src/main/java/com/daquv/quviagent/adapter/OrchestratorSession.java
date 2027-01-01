package com.daquv.quviagent.adapter;

import java.util.List;
import java.util.OptionalLong;
import java.util.concurrent.Flow;

import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import java.util.Optional;

/**
 * 열린 오케스트레이터 세션. 한 번에 턴 하나가 돈다.
 *
 * <p>계약: 모든 메서드는 어느 스레드에서든 부를 수 있다. {@link #events()} 의 구독자는 이벤트를 따라가야 한다 — 느리면
 * 턴이 그만큼 늦어진다. 구독 전의 이벤트는 받지 못한다.
 */
public interface OrchestratorSession {

    /** 불투명 — agent 가 저장하고 같은 어댑터로만 이어 연다. */
    String orchestratorSessionId();

    /**
     * 이어 열라고 준 기록이 오케스트레이터에 없거나 잘려 있어 새 기록으로 시작하는가 — 그러면 지금까지의 대화를 agent 가 첫 말 앞에 싣는다.
     */
    default boolean recordMissing() {
        return false;
    }

    /**
     * 도는 턴이 있으면 다음 도구 경계에서 합류하고({@link SayMode#JOINED}), 없으면 새 턴을 시작한다.
     *
     * @throws WorkflowBusyException 도는 턴을 다른 사람이 일으켰을 때 — 합류하지도 새 턴을 열지도 않는다
     */
    SayMode say(UserInput input);

    /** 도는 턴을 일으킨 사람의 키. 도는 턴이 없거나 일으킨 사람을 모르면 비어 있다. */
    default Optional<String> runningInitiator() {
        return Optional.empty();
    }

    /** 도는 턴의 id. 도는 턴이 없으면 비어 있다 — {@link #say} 가 돌려준 직후에 턴이 이미 끝났을 수 있다. */
    default Optional<String> runningWorkflowId() {
        return Optional.empty();
    }

    /** 이 세션이 연 뒤로 돌린 턴인가 — 오케스트레이터가 스스로 연 턴도 든다. 가리지 못하는 세션은 false 다. */
    default boolean ran(String workflowId) {
        return false;
    }

    /**
     * 도는 턴에 합류했지만 오케스트레이터가 아직 가져가지 않은 말, 보낸 차례대로 — 그 말은 아직 대화의 기록에 없다. 말이 늘 때마다
     * {@link com.daquv.quviagent.adapter.event.OrchestratorEvent.UntakenChanged} 를 낸다.
     */
    default List<String> untakenWords() {
        return List.of();
    }

    /** {@link #untakenWords} 와 같은 말들을 함께 보낸 첨부와 함께. */
    default List<AttachedNote.Words> untaken() {
        return untakenWords().stream().map(text -> new AttachedNote.Words(text, List.of())).toList();
    }

    /** {@link #untakenWords} 의 말을 거둘 수 있는가. */
    default boolean canWithdraw() {
        return false;
    }

    /**
     * 오케스트레이터가 아직 가져가지 않은 말 하나를 거둔다 — 거둔 말은 오케스트레이터에 닿지 않고 대화에도 서지 않는다. 같은 말이 여럿이면
     * 마지막에 보낸 것이다. 거뒀는지 알 수 없으면 던진다.
     *
     * @param text {@link #untakenWords} 가 말한 그대로
     * @return 거뒀으면 true. 이미 가져갔거나 그런 말이 없으면 false
     */
    default boolean withdraw(String text) {
        return false;
    }

    /** 이 세션이 열려 있는 동안에는 다른 프로세스가 같은 대화를 이어 열지 못하는가 — 그렇다면 그쪽이 열기 전에 닫아야 한다. */
    default boolean holdsRecordAlone() {
        return false;
    }

    /**
     * 오케스트레이터가 마지막으로 무엇이든 보낸 때({@link System#nanoTime}) — 이벤트로 옮기지 않는 것(생각, 서브에이전트의 글)도 센다. 비어 있으면
     * 침묵을 잴 수 없는 세션이다.
     */
    default OptionalLong lastHeardNanos() {
        return OptionalLong.empty();
    }

    /** 턴이 끝난 뒤에도 오케스트레이터 자신이 돌리는 백그라운드 작업이 있는가 — 끝나면 스스로 턴을 연다. */
    default boolean hasBackgroundWork() {
        return false;
    }

    /** {@link #hasBackgroundWork} 의 작업들. 알 수 없으면 던진다. */
    default BackgroundTask.Running backgroundTasks() {
        return hasBackgroundWork() ? new BackgroundTask.Running(List.of(), 1) : BackgroundTask.Running.NONE;
    }

    /**
     * 백그라운드 작업 하나를 끝낸다 — 도는 턴과 다른 작업은 그대로다. 끝냈는지 알 수 없으면 던진다.
     *
     * @return 끝냈으면 true. 그런 작업이 돌지 않으면 false
     */
    default boolean stopBackgroundTask(String taskId) {
        return false;
    }

    /** 통로나 프로세스가 끝나 이 세션으로는 더 말할 수 없는가 — 한 번 true 면 늘 true 다. 다음 말은 닫고 다시 연 세션에서 이어진다. */
    default boolean gone() {
        return false;
    }

    /** 질문 대기를 푼다 — 멈췄던 턴이 같은 턴 안에서 이어진다. 모르는 {@code questionId} 는 {@link IllegalArgumentException}. */
    void answer(String questionId, Answer answer);

    /**
     * 도는 턴을 멈춘다. 아직 가져가지 않은 말({@link #untakenWords})은 보낸 차례대로 곧 다음 턴을 연다. 세션은 남아 다음 {@link #say} 가 새
     * 턴을 연다. 도는 턴이 없으면 아무 일도 없다.
     */
    void interrupt();

    /** {@link #interrupt} 와 같고, 끊긴 도구 호출의 결과가 {@code cause} 를 말한다. 까닭을 싣지 못하는 어댑터는 그냥 멈춘다. */
    default void interrupt(StopCause cause) {
        interrupt();
    }

    /** {@link #interrupt} 와 같되 가져가지 않은 말이 여기서 턴을 열지 않는다 — 이 세션이 이어 돌면 안 될 때. 가리지 못하는 어댑터는 그냥 멈춘다. */
    default void interruptOnly() {
        interrupt();
    }

    /**
     * 도는 도구를 백그라운드로 옮겨, 가져가지 않은 말을 같은 턴이 지금 받게 한다.
     *
     * @return 옮겼으면 true. 옮길 수 없는 것이 돌거나 글만 쓰는 중이면 false — 아무것도 바꾸지 않았다
     */
    default boolean yieldToWords() {
        return false;
    }

    /**
     * 돌고 있는 도구 호출 하나를 끊는다 — 턴은 이어지고, 모델은 "사람이 이 도구를 중지했다"는 도구 결과를 받는다.
     *
     * @param toolCallId 돌고 있는 {@code toolCall} 항목의 id
     * @return 끊었으면 true. 그런 호출이 없거나 이미 끝났으면 false
     * @throws UnsupportedOperationException {@link com.daquv.quviagent.adapter.Capabilities#toolInterrupt()} 가 false 인 어댑터
     */
    default boolean interruptTool(String toolCallId) {
        throw new UnsupportedOperationException("이 오케스트레이터는 도구 호출 하나를 끊지 못한다");
    }

    /** {@link WorkflowToken#instructions} 를 자기 지시 자리에 싣는가 — 아니면 릴레이의 서버 지시로도 줘야 모델에 닿는다. */
    default boolean takesInstructions() {
        return true;
    }

    /**
     * 다음 턴부터 이 모델로 답한다 — 세션과 백그라운드 작업은 그대로다. 턴 사이에, {@link #refreshTurnCredentials} 앞에 부른다. 열린 채로
     * 바꾸지 못하는 세션은 무시한다: 다시 열 때 바뀐다.
     *
     * @param model null 이면 대화가 고른 것이 없다 — 배포의 모델이다
     */
    default void useModel(String model) {
    }

    /** 릴레이 토큰 바인딩 갱신. 릴레이가 없는 어댑터는 무시한다. */
    default void refreshTurnCredentials(WorkflowToken token) {
    }

    /**
     * 마지막 {@link #refreshTurnCredentials} 가 건넨 토큰을 쓰지 않고 {@link WorkflowToken#held} 가운데 하나에 그대로 서 있는가 —
     * 백그라운드 작업이 그 토큰으로 돈다. 그러면 다음 턴도 그 토큰으로 돌므로 거두면 안 된다.
     */
    default boolean keptEarlierToken() {
        return false;
    }

    Flow.Publisher<OrchestratorEvent> events();

    /**
     * 구독자가 지금 받고 있는 이벤트의 자리 — {@code onNext} 안에서 그 스레드로만 부른다. 번호로 읽지 않는 세션이거나, 같은 번호의 이벤트가 더
     * 남아 있으면 비어 있다: 이 자리까지 적었다고 말해도 되는 때에만 준다.
     */
    default Optional<EventPosition> position() {
        return Optional.empty();
    }

    /** 기록이 {@code position} 까지 담았다 — 세션을 쥔 쪽이 거기까지는 놓아도 된다. 던지지 않는다. */
    default void recorded(EventPosition position) {
    }

    /**
     * 쉬는 세션의 자원을 놓는다 — 이어 열면 그 자리에서 이어진다. 세션이 이 프로세스 밖에서도 살 수 있으면 끝내지 않고 통로만 놓는다. 도는 턴이
     * 없을 때만 부르고, 부른 뒤에는 {@link #close} 한 세션과 같다.
     */
    default void letGo() {
        close();
    }

    /** 도는 턴을 멈추고 자원을 놓는다. 두 번 불러도 된다. */
    void close();
}
