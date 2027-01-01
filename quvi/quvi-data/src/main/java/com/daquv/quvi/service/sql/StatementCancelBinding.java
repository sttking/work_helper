package com.daquv.quvi.service.sql;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.util.CancelScope;
import lombok.extern.slf4j.Slf4j;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 이 스레드가 여는 SQL 실행을 한 실행 단위(turn 등)의 취소에 묶는다 — 취소 순간 도는 문장을 DB 에서 끊는다.
 *
 * <p>취소 플래그는 이미 DB 로 나간 문장을 끊지 못한다: 결과가 오거나 실행 시간 상한이 칠 때까지 문장·연결·스레드를 문다.
 * 실행 경로({@link SqlExecutor}·{@link BigQueryService})가 문장을 보내기 직전에 {@link #register} 로 손잡이를 건다.
 * 문장을 끊을 손잡이가 없는 gateway 왕복({@link ProxyService})은 {@link #interruptOnCancel} 로 기다리는 스레드를 깨운다.
 * 묶인 것이 없는 스레드에서는 아무 일도 하지 않는다.
 */
@Slf4j
public final class StatementCancelBinding {

    private static final ThreadLocal<CancelScope> CURRENT = new ThreadLocal<>();

    // 취소 hook 은 취소를 부른 스레드에서 돌고 막히면 안 된다 — Statement.cancel()·job 취소는 DB 왕복이라 따로 돌린다.
    // 실행 시간 상한의 watchdog 스레드를 쓰지 않는 이유: 응답 없는 서버에 매달린 취소 하나가 상한 감시를 멈춘다.
    private static final ExecutorService CANCELLER = Executors.newCachedThreadPool(runnable -> {
        Thread thread = new Thread(runnable, "sql-statement-cancel");
        thread.setDaemon(true);
        return thread;
    });

    private static final CancelScope.Registration NONE = () -> { };

    private StatementCancelBinding() {
    }

    /**
     * 반환 핸들을 닫을 때까지 이 스레드가 여는 실행을 {@code scope} 의 취소에 묶는다. 닫으면 직전 값으로 돌아가 중첩해도 된다.
     * {@code null} 이면 아무것도 묶지 않는다.
     */
    public static CancelScope.Registration bind(CancelScope scope) {
        if (scope == null) {
            return NONE;
        }
        CancelScope previous = CURRENT.get();
        CURRENT.set(scope);
        return () -> {
            if (previous == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous);
            }
        };
    }

    /** 이 스레드에 묶인 실행 단위가 취소됐는가 — 문장이 끊겨 돌아온 예외가 우리가 끊은 것인지 가를 때 읽는다. */
    public static boolean cancelled() {
        CancelScope scope = CURRENT.get();
        return scope != null && scope.isCancelled();
    }

    /**
     * 문장을 보내기 직전에 부른다. 반환 핸들은 실행이 끝나면 닫는다 — 안 닫으면 오래 사는 turn 의 뒤늦은 취소가 이미 끝난
     * 문장에 닿는다. 묶인 실행 단위가 이미 취소됐으면 보내지 않도록 던진다.
     */
    static CancelScope.Registration register(SqlExecutor.RunningQuery running) {
        CancelScope scope = CURRENT.get();
        if (scope == null) {
            return NONE;
        }
        if (scope.isCancelled()) {
            throw new BusinessException(ExceptionMessage.SQL_EXECUTION_FAILED, "실행이 중지되어 SQL 을 보내지 않았습니다.");
        }
        return scope.onCancel(() -> CANCELLER.execute(() -> cancelQuietly(running)));
    }

    /**
     * gateway 응답을 기다리기 직전에 부른다 — 취소되면 이 스레드를 인터럽트해 기다림을 깨운다(gateway 쪽 실행은 끊지 못한다).
     * 반환 핸들은 기다림이 끝나는 대로 닫는다: 닫은 뒤에는 인터럽트가 오지 않고, 이 핸들이 건 인터럽트는 지워진다.
     * 묶인 실행 단위가 이미 취소됐으면 보내지 않도록 던진다.
     */
    static CancelScope.Registration interruptOnCancel() {
        CancelScope scope = CURRENT.get();
        if (scope == null) {
            return NONE;
        }
        if (scope.isCancelled()) {
            throw new BusinessException(ExceptionMessage.SQL_EXECUTION_FAILED, "실행이 중지되어 SQL 을 보내지 않았습니다.");
        }
        WaitInterrupt wait = new WaitInterrupt(Thread.currentThread());
        CancelScope.Registration hook = scope.onCancel(wait::interrupt);
        return () -> {
            hook.close();
            wait.disarm();
        };
    }

    // 취소 hook 과 닫기가 겹쳐도 닫은 뒤의 인터럽트가 풀로 돌아간 스레드의 다음 작업에 닿지 않게 한 lock 아래에서 가른다.
    private static final class WaitInterrupt {
        private final Thread waiting;
        private boolean armed = true;
        private boolean fired;

        private WaitInterrupt(Thread waiting) {
            this.waiting = waiting;
        }

        private synchronized void interrupt() {
            if (armed) {
                fired = true;
                waiting.interrupt();
            }
        }

        // 기다리던 스레드 자신이 부른다.
        private synchronized void disarm() {
            armed = false;
            if (fired) {
                Thread.interrupted();
            }
        }
    }

    static void offload(Runnable task) {
        CANCELLER.execute(task);
    }

    private static void cancelQuietly(SqlExecutor.RunningQuery running) {
        log.info("실행 중지 — 도는 SQL 을 취소합니다");
        try {
            running.cancel();
        } catch (Exception e) {
            log.warn("SQL 취소 실패(이미 종료됐거나 드라이버 미지원): {}", e.toString());
        }
    }
}
