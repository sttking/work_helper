package com.daquv.quvi.service.sql;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;

import java.sql.Statement;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * Purpose: property — 응답 없는 DB 에 매달린 {@code Statement.cancel()} 하나가 다른 연결 statement 의
 * 실행 시간 상한 감시를 멈추지 않는다. watchdog 스레드는 JVM 에서 하나라 cancel 을 그 스레드에서 돌리면
 * 한 연결의 장애가 전 연결의 2겹을 끈다.
 */
@Isolated
class SqlExecutorWatchdogIsolationTest {

    @Test
    @DisplayName("한 statement 의 cancel 이 매달려도 다른 statement 의 감시 작업은 제때 cancel 한다")
    void hungCancelDoesNotStallOtherWatches() throws Exception {
        SqlExecutor executor = new SqlExecutor(null, null, null, null, null, 0);
        CountDownLatch hungEntered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Statement hung = mock(Statement.class);
        doAnswer(inv -> {
            hungEntered.countDown();
            release.await(30, TimeUnit.SECONDS);
            return null;
        }).when(hung).cancel();
        Statement healthy = mock(Statement.class);
        CountDownLatch healthyCancelled = new CountDownLatch(1);
        doAnswer(inv -> {
            healthyCancelled.countDown();
            return null;
        }).when(healthy).cancel();

        try {
            executor.scheduleCancel(hung, 1L, 10, TimeUnit.MILLISECONDS);
            assertThat(hungEntered.await(5, TimeUnit.SECONDS)).isTrue();

            executor.scheduleCancel(healthy, 2L, 10, TimeUnit.MILLISECONDS);

            assertThat(healthyCancelled.await(5, TimeUnit.SECONDS)).isTrue();
            verify(healthy).cancel();
        } finally {
            release.countDown();
            executor.shutdownWatchdog();
        }
    }
}
