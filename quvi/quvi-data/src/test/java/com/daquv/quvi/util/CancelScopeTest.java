package com.daquv.quvi.util;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — 등록과 취소가 겹쳐도 hook 은 정확히 한 번 돈다. 하나라도 빠지면 그 hook 이 끊을 실행이 중지 뒤에도
 *          돌고("중지했는데 계속 돈다"), 두 번 돌면 shutdown·abort 가 엉뚱한 다음 작업을 친다.
 */
class CancelScopeTest {

    private static final int ROUNDS = 200;
    private static final int REGISTRANTS = 8;

    @Test
    void everyHookFiresExactlyOnceWhenRegistrationRacesTheCancel() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(REGISTRANTS + 1);
        try {
            for (int round = 0; round < ROUNDS; round++) {
                CancelScope scope = new CancelScope();
                List<AtomicInteger> fired = new ArrayList<>();
                for (int i = 0; i < REGISTRANTS; i++) {
                    fired.add(new AtomicInteger());
                }
                CountDownLatch go = new CountDownLatch(1);
                List<Future<?>> tasks = new ArrayList<>();
                for (AtomicInteger counter : fired) {
                    tasks.add(pool.submit(() -> {
                        go.await();
                        return scope.onCancel(counter::incrementAndGet);
                    }));
                }
                tasks.add(pool.submit(() -> {
                    go.await();
                    return scope.cancel();
                }));
                go.countDown();
                for (Future<?> task : tasks) {
                    task.get(10, TimeUnit.SECONDS);
                }
                scope.cancel();

                assertThat(fired).as("round %d", round).allSatisfy(c -> assertThat(c).hasValue(1));
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void aClosedRegistrationNeverFires() {
        CancelScope scope = new CancelScope();
        AtomicInteger kept = new AtomicInteger();
        AtomicInteger closed = new AtomicInteger();
        scope.onCancel(kept::incrementAndGet);
        scope.onCancel(closed::incrementAndGet).close();

        scope.cancel();

        assertThat(kept).hasValue(1);
        assertThat(closed).hasValue(0);
    }
}
