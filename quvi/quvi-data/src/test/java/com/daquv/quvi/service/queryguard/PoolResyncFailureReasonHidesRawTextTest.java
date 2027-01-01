package com.daquv.quvi.service.queryguard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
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
 * Purpose: invariant — 판정측 pool 재동기가 실패하면 Query Guard 개요에 나가는 사유는 고정 문구와 오류 ID 뿐이고,
 * 예외 원문은 같은 ID 를 실은 ERROR log 줄에만 있다. 재시도가 이어 실패해도 사유의 ID 는 그 ERROR 줄을 가리킨다.
 *
 * Rule: SS-I9
 */
// log 를 붙잡으므로 옆 클래스와 같이 돌지 않는다 — logback 재초기화가 붙인 appender 를 떨어뜨린다.
@Isolated
class PoolResyncFailureReasonHidesRawTextTest {

    private static final long CONN_ID = 9_802L;
    private static final String RAW = "Connection refused: wlknn.internal:8443 /pool/replace";
    private static final Pattern ERROR_ID = Pattern.compile("\\(error ID: ([0-9a-f-]{36})\\)$");

    private final SimilarityService similarityService = mock(SimilarityService.class);
    private final QueryGuardSafePoolSyncTracker tracker = new QueryGuardSafePoolSyncTracker();
    private QueryGuardSafePoolResyncService resync;

    private Logger logger;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        ObjectProvider<SafePoolSource> source = mock(ObjectProvider.class);
        when(source.getObject()).thenReturn(mock(SafePoolSource.class));
        resync = new QueryGuardSafePoolResyncService(similarityService, source, mock(DbSourceRepository.class),
                tracker, mock(QueryGuardPoolGenerationService.class));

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
    void shownReasonCarriesTheIdOfTheErrorLineHoldingTheRawText() {
        doThrow(new IllegalStateException(RAW))
                .when(similarityService).replaceSafePool(eq(CONN_ID), any(), anyLong(), anyList());

        resync.scheduleSafePoolResync(CONN_ID);
        String firstReason = tracker.failureFor(CONN_ID).message();
        resync.retryFailedSafePoolResyncs();

        String reason = tracker.failureFor(CONN_ID).message();
        assertThat(reason).startsWith(QueryGuardSafePoolResyncService.RESYNC_FAILED).doesNotContain(RAW);
        assertThat(reason).as("재시도 실패가 사유의 ID 를 보이지 않는 DEBUG 줄로 옮기지 않는다").isEqualTo(firstReason);
        Matcher id = ERROR_ID.matcher(reason);
        assertThat(id.find()).as("사유는 찾을 log 줄을 가리켜야 한다: %s", reason).isTrue();
        assertThat(appender.list)
                .as("원문을 남긴 ERROR 줄이 사유와 같은 ID 를 싣는다")
                .anySatisfy(line -> {
                    assertThat(line.getLevel()).isEqualTo(Level.ERROR);
                    assertThat(line.getFormattedMessage()).contains(id.group(1));
                    assertThat(line.getThrowableProxy().getMessage()).isEqualTo(RAW);
                });
    }
}
