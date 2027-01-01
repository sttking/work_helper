package com.daquv.quvi.service.scheduler;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 오래 도는 tick 은 부른 스케줄러 스레드를 붙잡지 않고 자기 스레드에서 돌며, 앞 tick 이 아직 돌면 겹쳐 돌지
 * 않는다. 공유 풀 4개 스레드를 긴 tick 이 다 잡으면 SSE heartbeat·relay drain 이 함께 멈췄다.
 */
@Isolated
class OwnThreadTickTest {

    @Test
    void aLongTickRunsOffTheCallingThreadAndDoesNotOverlap() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<String> ranOn = new AtomicReference<>();
        try (OwnThreadTick tick = new OwnThreadTick("long-job")) {
            boolean first = tick.submit(() -> {
                ranOn.set(Thread.currentThread().getName());
                started.countDown();
                try {
                    release.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });

            assertThat(first).isTrue();
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(ranOn.get()).isEqualTo("long-job");
            assertThat(tick.submit(() -> { })).as("앞 tick 이 돌고 있다").isFalse();

            release.countDown();
        }
    }

    /** Purpose: incident — tick 본문이 던진 Error(예: StackOverflowError)가 로그 없이 사라져 정지가 보이지 않았다. */
    @Test
    void anErrorThrownByTheBodyIsLoggedAndTheNextTickStillRuns() throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger(OwnThreadTick.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try (OwnThreadTick tick = new OwnThreadTick("failing-job")) {
            CountDownLatch done = new CountDownLatch(1);
            assertThat(tick.submit(() -> {
                throw new StackOverflowError("boom");
            })).isTrue();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (appender.list.stream().noneMatch(e -> e.getLevel() == Level.ERROR) && System.nanoTime() < deadline) {
                Thread.sleep(10);
            }

            assertThat(appender.list).anyMatch(e -> e.getLevel() == Level.ERROR
                    && e.getThrowableProxy() != null
                    && e.getThrowableProxy().getClassName().equals(StackOverflowError.class.getName()));
            boolean accepted = false;
            while (!accepted && System.nanoTime() < deadline) {
                accepted = tick.submit(done::countDown);
                if (!accepted) {
                    Thread.sleep(10);
                }
            }
            assertThat(done.await(5, TimeUnit.SECONDS)).as("앞 tick 이 Error 로 끝나도 다음 tick 이 돈다").isTrue();
        } finally {
            logger.detachAppender(appender);
        }
    }
}
