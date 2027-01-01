package com.daquv.quviagent.llm.common;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import lombok.extern.slf4j.Slf4j;

/**
 * 진행 중인 LLM HTTP 호출을 <b>실제로 끊기 위한</b> abort scope — 하나의 실행 단위(turn) 에 하나.
 *
 * <p>취소는 원래 협조적이다: 실행기가 {@code cancelled} 플래그를 세우면 iteration 경계에서 스스로
 * 멈춘다. 문제는 <em>이미 나가 있는 HTTP 요청</em>이다 — 플래그는 소켓을 건드리지 못하므로 그
 * 호출은 응답이 오거나 request timeout(기본 300s, {@link LlmHttpClient})이 칠 때까지 반환하지 않고,
 * 그동안 llmExecutor 스레드 하나와 소켓 하나를 물고 있으면서 읽을 사람 없는 토큰을 계속 생성한다.
 * 이 scope 가 그 구간을 닫는다.
 *
 * <p><b>전달 경로</b>: 실행기가 {@code state} 에 scope 를 실어두면 node 가 LLM 호출을 <em>제출하는
 * 스레드</em>에 {@link #bind} 하고, {@link com.daquv.quviagent.llm.util.LlmAsync#supplyAsync}가 MDC 와 같은
 * 방식으로 제출 시점 scope 를 worker 스레드로 옮긴다. 실제 호출을 수행하는 쪽({@link LlmHttpClient},
 * 그리고 자체 HTTP 스택을 쓰는 provider SDK 델리게이트)은 그 스레드에서 {@link #enterCurrent} 로
 * 자신을 등록한다. 즉 <b>취소 신호가 소켓을 쥔 스레드까지 도달하는 유일한 통로</b>다.
 *
 * <p><b>끊는 방법은 둘</b>이고 어느 하나에만 기대지 않는다:
 * <ul>
 *   <li>등록된 스레드 인터럽트 — {@code HttpClient.send} 는 {@code InterruptedException},
 *       응답 스트림 read 는 {@code InterruptedIOException} 으로 깨어난다.</li>
 *   <li>플래그 확인 — 스트리밍 경로는 SSE 라인이 계속 도착하므로 라인 경계에서 확인하면
 *       인터럽트 의미론과 무관하게 결정적으로 빠져나온다.</li>
 * </ul>
 *
 * <p>race 는 등록 순서로 닫는다: {@link #enter} 는 <em>먼저 등록하고 나중에</em> 취소 여부를 보고,
 * {@link #abort} 는 <em>먼저 플래그를 세우고 나중에</em> 순회한다. 따라서 abort 순간에 진입하는
 * 호출은 인터럽트를 받거나 플래그를 보거나 둘 중 하나에 반드시 걸린다.
 */
@Slf4j
public final class LlmAbortScope {

    /** 현재 스레드에 바인딩된 scope. 없으면 abort 기능이 비활성인 것과 같다(모든 경로 null-safe). */
    private static final ThreadLocal<LlmAbortScope> CURRENT = new ThreadLocal<>();

    /** 지금 이 scope 로 HTTP 를 수행 중인 스레드들 — 한 turn 이 동시에 여러 호출을 낼 수 있다. */
    private final Set<Thread> inFlight = ConcurrentHashMap.newKeySet();

    // HTTP 를 쥔 스레드가 없는 기다림(재시도 대기) — 인터럽트할 스레드가 없으니 abort 가 직접 깨운다.
    private final Set<Runnable> abortListeners = ConcurrentHashMap.newKeySet();

    private volatile boolean aborted;

    /** 바인딩/등록 해제 핸들. 되돌리는 것 외의 일은 하지 않으며 예외를 던지지 않는다. */
    @FunctionalInterface
    public interface Binding extends AutoCloseable {
        @Override
        void close();
    }

    /** 이 스레드에 바인딩된 scope (없으면 {@code null}). */
    public static LlmAbortScope current() {
        return CURRENT.get();
    }

    /**
     * 이 스레드에 scope 를 바인딩한다 — {@code null} 이면 바인딩 해제(취소 기능 없이 동작).
     * 반환된 핸들을 닫으면 직전 값으로 복원되므로 중첩해도 안전하다.
     */
    public static Binding bind(LlmAbortScope scope) {
        LlmAbortScope previous = CURRENT.get();
        if (scope == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(scope);
        }
        return () -> {
            if (previous == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous);
            }
        };
    }

    public boolean isAborted() {
        return aborted;
    }

    /**
     * 취소 확정 — 이후의 호출은 시작조차 하지 않고, 지금 물려 있는 호출은 인터럽트로 끊는다.
     * 취소를 결정한 아무 스레드에서나 호출할 수 있고 멱등이다.
     */
    public void abort() {
        if (aborted) {
            return;
        }
        aborted = true;                 // 순회보다 먼저 — 진입 중인 호출이 플래그를 보게 한다
        int interrupted = 0;
        for (Thread t : inFlight) {
            t.interrupt();
            interrupted++;
        }
        abortListeners.forEach(Runnable::run);
        if (interrupted > 0) {
            log.info("LLM 호출 abort — 진행 중 {}건 인터럽트(취소 시점의 in-flight HTTP)", interrupted);
        }
    }

    /**
     * abort 때 부를 일을 건다 — 반환 핸들을 닫으면 떼어진다. 이미 abort 됐으면 바로 부른다. {@code listener} 는 abort 한
     * 스레드에서 돌고, 등록과 abort 가 겹치면 두 번 불릴 수 있으므로 막히지 않고 멱등이어야 한다.
     */
    public Binding onAbort(Runnable listener) {
        abortListeners.add(listener);   // 확인보다 먼저 — enter 와 같은 순서로 abort 를 놓치지 않는다
        if (aborted) {
            listener.run();
        }
        return () -> abortListeners.remove(listener);
    }

    /**
     * 실제 호출을 수행하는 스레드가 스스로 등록한다. 반환 핸들은 반드시 {@code finally} 에서 닫아야
     * 한다 — 안 닫으면 호출이 끝난 뒤에 도착한 abort 가 엉뚱한 작업을 하고 있는 그 스레드를
     * 인터럽트한다. scope 가 없으면 아무 일도 하지 않는 핸들이다(취소 비활성).
     *
     * <p>호출 자리는 두 곳이다: HTTP 를 직접 수행하는 {@link LlmHttpClient} 와, 자체 HTTP 스택을
     * 쓰는 provider SDK 델리게이트. <b>SDK 경로가 이걸 부르지 않으면</b> 그 provider 만 취소가 닿지
     * 않아, 취소한 turn 의 호출이 끝까지 살아있고 결과가 취소가 아니라 에러로 보고된다.
     */
    public static Binding enterCurrent() {
        LlmAbortScope scope = current();
        return scope == null ? NO_OP : scope.enter();
    }

    /**
     * 취소가 확정됐으면 이 호출을 시작/계속하지 않는다 — 호출 직전과, 예외로 깨어난 자리에서 부른다
     * (인터럽트로 깨진 호출을 "실패" 가 아니라 "취소" 로 보고하게 만드는 것이 이 두 번째 호출이다).
     *
     * <p>인터럽트 플래그를 여기서 <b>소비</b>하는 것이 중요하다 — llmExecutor 는 스레드를 재사용하므로
     * 플래그를 남긴 채 반환하면 다음 작업이 엉뚱한 곳에서 인터럽트를 맞는다.
     */
    public static void checkAborted(String provider, Throwable cause) {
        LlmAbortScope scope = current();
        if (scope != null && scope.isAborted()) {
            Thread.interrupted();
            throw new LlmCancelledException("LLM 호출이 취소되어 중단되었습니다", provider, cause);
        }
    }

    /**
     * 등록하고, 핸들을 닫을 때 해제 + 인터럽트 뒷정리까지 한다. abort 가 <b>반환 직전</b>에
     * 도착하면(해제 전 마지막 순간) 예외 없이 성공한 호출의 스레드에 플래그만 남는데, 이 스레드는
     * 풀로 돌아가므로 여기서 끝낸다. 취소된 turn 의 결과는 어차피 상위에서 버려지니 플래그를 지워도
     * 잃는 정보가 없다.
     */
    private Binding enter() {
        Thread self = Thread.currentThread();
        inFlight.add(self);             // 확인보다 먼저 — abort 가 이 스레드를 놓치지 않게 한다
        return () -> {
            inFlight.remove(self);
            if (aborted) {
                Thread.interrupted();
            }
        };
    }

    private static final Binding NO_OP = () -> { };
}
