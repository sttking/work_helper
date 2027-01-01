package com.daquv.quvi.service.scheduler;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

import lombok.extern.slf4j.Slf4j;

/**
 * 오래 도는 tick 을 공유 스케줄러 풀 밖, 이름 붙은 자기 스레드 하나에서 돌린다. 앞 tick 이 아직 돌면 이번 것은 건너뛴다.
 *
 * <p>모든 {@code @Scheduled} 가 작은 공유 풀을 쓴다. 고객 DB·LLM 을 분 단위로 쓰는 tick 이 그 스레드 위에서 돌면, 넷이 겹치는
 * 순간 SSE heartbeat·relay drain 같은 짧고 시간에 민감한 tick 이 함께 멈추고 로그에는 아무것도 남지 않는다.
 */
@Slf4j
public final class OwnThreadTick implements AutoCloseable {

    private final String name;
    private final ExecutorService worker;
    private final AtomicBoolean running = new AtomicBoolean();

    public OwnThreadTick(String name) {
        this.name = name;
        this.worker = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, name);
            t.setDaemon(true);
            return t;
        });
    }

    /** @return 넘겼으면 true, 앞 tick 이 아직 돌아 건너뛰었으면 false */
    public boolean submit(Runnable body) {
        if (!running.compareAndSet(false, true)) {
            log.debug("[{}] 앞 tick 이 아직 돈다 — 이번 tick 은 건너뛴다", name);
            return false;
        }
        try {
            worker.submit(() -> {
                try {
                    body.run();
                } catch (Throwable e) {
                    // tick 은 죽으면 안 된다 — 한 번의 예외로 멈추면 그 정지가 화면에 안 보인다.
                    // Error(StackOverflowError 등)도 잡는다: submit 이 돌려준 Future 에 담겨 아무도 읽지 않으면 로그 없이 사라진다.
                    log.error("[{}] tick 실패", name, e);
                } finally {
                    running.set(false);
                }
            });
            return true;
        } catch (RejectedExecutionException e) {
            running.set(false);
            return false;
        }
    }

    /** 넘긴 tick 이 아직 끝나지 않았는가 — 스레드를 기다리는 동안도 참이다. */
    public boolean isRunning() {
        return running.get();
    }

    @Override
    public void close() {
        worker.shutdownNow();
    }
}
