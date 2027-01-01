package com.daquv.quvi.config;

import com.daquv.quvi.util.Async;
import com.daquv.quvi.util.AsyncExecutorSwap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — a closed Spring context leaves no shut-down executor behind in {@code Async}:
 *          work submitted after it closes still runs, and a context still open keeps its own executor.
 */
// Async 의 executor 는 JVM 에 하나뿐인 static 이라 혼자 돌고, 끝나면 앞서 있던 executor 를 되돌린다.
@Isolated
class ClosedContextLeavesNoAsyncExecutorTest {

    @Test
    void closingAContextReleasesOnlyItsOwnExecutors() throws Exception {
        try (AsyncExecutorSwap db = AsyncExecutorSwap.use(null)) {
            AnnotationConfigApplicationContext first = new AnnotationConfigApplicationContext(AsyncExecutorConfig.class);
            AnnotationConfigApplicationContext second = new AnnotationConfigApplicationContext(AsyncExecutorConfig.class);

            first.close();
            assertThat(dbWorker()).as("먼저 닫힌 context 가 아직 열린 context 의 executor 를 치우면 안 된다")
                    .startsWith("QuviDbExec-");

            second.close();
            assertThat(dbWorker()).as("닫힌 context 의 executor 가 남으면 제출이 거절된다")
                    .doesNotStartWith("QuviDbExec-");
        }
    }

    private static String dbWorker() throws Exception {
        return Async.supplyAsync(() -> Thread.currentThread().getName()).get(10, TimeUnit.SECONDS);
    }
}
