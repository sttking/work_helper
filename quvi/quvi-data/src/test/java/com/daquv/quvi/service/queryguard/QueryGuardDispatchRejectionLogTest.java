package com.daquv.quvi.service.queryguard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.LocalTime;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.Isolated;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.core.task.TaskRejectedException;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import com.daquv.quvi.service.audit.AuditLogService;

/**
 * Purpose: incident — 2026-10-29 (#2551) 앞 cycle 이 executor 를 붙들고 있어 야간 cycle dispatch 가 거부될 때마다
 * (다음 tick 이 PAUSED 를 재개하는 정상 경로) ERROR 와 stack trace 를 남겨 오류 알림을 오염시켰다. 거부는 WARN 한 줄이고,
 * 그 밖의 dispatch 실패만 ERROR 다. 같은 건에서 야간 창보다 짧은 stale-running-timeout-ms 경고도 기동 후 바뀔 수 없는
 * 설정인데 stale sweep 마다(기본 5분) 되풀이됐다 — 기동 시 한 번만 남긴다.
 */
// 옆 클래스가 Spring 컨텍스트를 띄우면 logback 이 다시 초기화되며 붙인 appender 가 떨어진다.
@Isolated
@ExtendWith(MockitoExtension.class)
class QueryGuardDispatchRejectionLogTest {

    @Mock
    private QueryGuardRunService runService;

    @Mock
    private QueryGuardScheduleService scheduleService;

    @Mock
    private QueryGuardSafePoolResyncService poolResync;

    @Mock
    private AuditLogService auditLogService;

    @Mock
    private QueryGuardSettingsResolver settingsResolver;

    private QueryGuardScheduleDispatcher dispatcher;

    private Logger logger;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        dispatcher = new QueryGuardScheduleDispatcher(runService, scheduleService, poolResync, auditLogService,
                settingsResolver, 0L, 0L, Clock.systemUTC());
        logger = (Logger) LoggerFactory.getLogger(QueryGuardScheduleDispatcher.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
    }

    @Test
    void rejectedDispatchIsOneWarnWithoutStackTrace() {
        // @Async 프록시는 executor 의 거부를 TaskRejectedException 으로 감싸 던진다.
        doThrow(new TaskRejectedException("executor busy"))
                .when(scheduleService).continueCycleAsync(eq("run-1"), any(), any());

        dispatcher.dispatch("resume", "run-1", LocalTime.of(2, 0), LocalTime.of(6, 0));

        assertThat(appender.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getThrowableProxy()).isNull();
        });
    }

    @Test
    void otherDispatchFailureStaysErrorWithStackTrace() {
        doThrow(new IllegalStateException("boom"))
                .when(scheduleService).continueCycleAsync(eq("run-1"), any(), any());

        dispatcher.dispatch("resume", "run-1", LocalTime.of(2, 0), LocalTime.of(6, 0));

        assertThat(appender.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.ERROR);
            assertThat(event.getThrowableProxy()).isNotNull();
        });
    }

    @Test
    void shortenedStaleThresholdIsWarnedOnceNotPerSweep() {
        when(settingsResolver.nightlyWindow()).thenReturn(Optional.of(
                new QueryGuardSettingsResolver.NightlyWindow(LocalTime.of(2, 0), LocalTime.of(6, 0))));
        long hourMs = 3_600_000L;
        QueryGuardScheduleDispatcher shortened = new QueryGuardScheduleDispatcher(runService, scheduleService,
                poolResync, auditLogService, settingsResolver, hourMs, 2 * hourMs, Clock.systemUTC());

        shortened.cleanupOrphanedRuns();
        shortened.sweepStaleRuns();
        shortened.sweepStaleRuns();

        assertThat(appender.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getFormattedMessage()).contains("stale-running-timeout-ms");
        });
    }
}
