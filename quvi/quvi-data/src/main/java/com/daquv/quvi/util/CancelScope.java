package com.daquv.quvi.util;

import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;

import lombok.extern.slf4j.Slf4j;

/**
 * 한 실행 단위(turn·Eval Run·Workflow)의 취소 — 플래그 하나와, 취소 순간 발화할 hook 들.
 *
 * <p>플래그만으로는 "중지했는데 계속 돈다" 가 남는다: 플래그는 다음 경계에서야 읽히므로 이미 나가 있는 LLM 호출·
 * 배치 풀·하위 실행은 hook 으로 그 자리에서 끊어야 한다. 하위 실행을 끊는 hook 이 그 실행의 scope 를 cancel 하면
 * 취소가 위에서 아래로 기다림 없이 내려간다.
 *
 * <p>계약: 취소 뒤에 등록한 hook 은 등록하는 자리에서 바로 돈다 — 등록/취소가 겹쳐도 살아남는 실행이 없다.
 * hook 은 취소를 부른 스레드에서 돌므로 막히지 않는 일(플래그·인터럽트·{@code shutdownNow})만 건다.
 * hook 하나의 예외는 나머지 hook 을 막지 않는다.
 */
@Slf4j
public final class CancelScope {

    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private final Queue<Hook> hooks = new ConcurrentLinkedQueue<>();

    /** hook 등록 해제 핸들. 여러 번 닫아도 된다. */
    @FunctionalInterface
    public interface Registration extends AutoCloseable {
        @Override
        void close();
    }

    private static final Registration NONE = () -> { };

    public boolean isCancelled() {
        return cancelled.get();
    }

    /** @return 이 호출이 처음 취소했으면 {@code true}. 여러 번 불러도 hook 은 한 번씩만 돈다 */
    public boolean cancel() {
        boolean first = cancelled.compareAndSet(false, true);
        Hook hook;
        while ((hook = hooks.poll()) != null) {
            hook.fire();
        }
        return first;
    }

    /**
     * 취소 순간 발화할 일. 실행이 끝나 더는 끊을 것이 없으면 반환 핸들을 닫는다 — 안 닫으면 오래 사는 scope(turn 등)에
     * 끝난 실행의 hook 이 쌓이고, 뒤늦은 취소가 이미 끝난 실행을 건드린다.
     */
    public Registration onCancel(Runnable action) {
        if (action == null) {
            return NONE;
        }
        Hook hook = new Hook(action);
        if (cancelled.get()) {
            hook.fire();
            return NONE;
        }
        hooks.add(hook);
        // 등록 직전에 cancel 이 큐를 비웠을 수 있다 — 다시 확인해 유실을 막는다.
        if (cancelled.get() && hooks.remove(hook)) {
            hook.fire();
        }
        return () -> hooks.remove(hook);
    }

    // 같은 Runnable 을 두 번 걸어도 해제가 제 것만 걷도록 등록마다 객체를 따로 둔다.
    private static final class Hook {
        private final Runnable action;

        private Hook(Runnable action) {
            this.action = action;
        }

        private void fire() {
            try {
                action.run();
            } catch (RuntimeException e) {
                log.warn("cancel hook 실행 실패: {}", e.toString());
            }
        }
    }
}
