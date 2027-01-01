package com.daquv.quvi.service.queryguard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;

import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.queryguard.gate.similarity.SafePoolSource;
import com.daquv.quvi.service.queryguard.gate.similarity.SimilarityService;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * Purpose: property — 판정측 pool 재동기가 계속 실패해도 ERROR(stack 포함)는 그 DbSource 가 실패 상태에 처음
 * 들어갈 때 한 줄뿐이고, 스케줄러 재시도의 실패는 ERROR 를 더하지 않으며, 회복은 INFO 한 줄로 남는다.
 * 실패한 채인 연결의 전량 재적재는 세대 폴링이 아니라 재시도 주기 하나로만 돈다.
 */
// 옆 클래스가 Spring 컨텍스트를 띄우면 LoggingSystem 이 logback 을 다시 초기화하며 appender 를 떼어 낸다.
@Isolated
class QueryGuardSafePoolResyncFailureLogTest {

    private static final long CONN_ID = 9_801L;

    private final SimilarityService similarityService = mock(SimilarityService.class);
    private final QueryGuardSafePoolSyncTracker tracker = new QueryGuardSafePoolSyncTracker();
    private final QueryGuardPoolGenerationService poolGeneration = mock(QueryGuardPoolGenerationService.class);
    private QueryGuardSafePoolResyncService resync;

    private Logger logger;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        ObjectProvider<SafePoolSource> source = mock(ObjectProvider.class);
        when(source.getObject()).thenReturn(mock(SafePoolSource.class));
        resync = new QueryGuardSafePoolResyncService(similarityService, source, mock(DbSourceRepository.class),
                tracker, poolGeneration);

        logger = (Logger) LoggerFactory.getLogger(QueryGuardSafePoolResyncService.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
    }

    @Test
    @DisplayName("재동기 실패가 이어져도 stack 있는 ERROR 는 한 줄, 재시도로 회복하면 INFO 한 줄")
    void repeatedResyncFailureLeavesOneError() {
        doThrow(new IllegalStateException("judging side down"))
                .doThrow(new IllegalStateException("judging side down"))
                .doThrow(new IllegalStateException("judging side down"))
                .doNothing()
                .when(similarityService).replaceSafePool(eq(CONN_ID), any(), anyLong(), anyList());

        resync.scheduleSafePoolResync(CONN_ID);
        resync.retryFailedSafePoolResyncs();
        resync.retryFailedSafePoolResyncs();

        assertThat(events(Level.ERROR)).singleElement()
                .satisfies(e -> assertThat(e.getThrowableProxy()).isNotNull());
        assertThat(tracker.failureFor(CONN_ID)).isNotNull();

        resync.retryFailedSafePoolResyncs();

        assertThat(tracker.failureFor(CONN_ID)).isNull();
        assertThat(events(Level.ERROR)).hasSize(1);
        assertThat(events(Level.INFO)).singleElement()
                .satisfies(e -> assertThat(e.getFormattedMessage()).contains("회복", "connId=" + CONN_ID));
    }

    @Test
    @DisplayName("실패한 적 없는 연결의 재동기 성공은 회복 INFO 를 남기지 않는다")
    void healthyResyncLogsNoRecovery() {
        doNothing().when(similarityService).replaceSafePool(eq(CONN_ID), any(), anyLong(), anyList());

        resync.scheduleSafePoolResync(CONN_ID);

        assertThat(events(Level.INFO)).isEmpty();
        assertThat(events(Level.ERROR)).isEmpty();
    }

    @Test
    @DisplayName("재동기가 실패한 채인 연결은 5초 세대 폴링이 다시 적재하지 않고 재시도 주기에 맡긴다")
    void staleGenerationPollLeavesFailedConnectionToRetry() {
        doThrow(new IllegalStateException("judging side down"))
                .doNothing()
                .when(similarityService).replaceSafePool(eq(CONN_ID), any(), anyLong(), anyList());
        when(similarityService.hasLivePool(CONN_ID)).thenReturn(true);
        when(poolGeneration.staleConnections()).thenReturn(Map.of(CONN_ID, 2L));

        resync.refreshStaleSafePools();
        resync.refreshStaleSafePools();
        resync.refreshStaleSafePools();

        verify(similarityService, times(1)).replaceSafePool(eq(CONN_ID), any(), anyLong(), anyList());
        assertThat(tracker.failureFor(CONN_ID)).isNotNull();

        resync.retryFailedSafePoolResyncs();

        verify(similarityService, times(2)).replaceSafePool(eq(CONN_ID), any(), anyLong(), anyList());
        assertThat(tracker.failureFor(CONN_ID)).isNull();
    }

    private List<ILoggingEvent> events(Level level) {
        return appender.list.stream().filter(e -> e.getLevel() == level).toList();
    }
}
