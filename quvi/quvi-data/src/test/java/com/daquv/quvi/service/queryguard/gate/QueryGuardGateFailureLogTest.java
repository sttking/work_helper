package com.daquv.quvi.service.queryguard.gate;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.service.queryguard.QueryGuardSettingsResolver;
import com.daquv.quvi.service.queryguard.QueryGuardSqlLifecycleService;
import com.daquv.quvi.service.queryguard.gate.QueryGuardGateService.QueryGuardGateDecision;
import com.daquv.quvi.service.queryguard.gate.similarity.SimilarityService;
import com.daquv.quvi.service.queryguard.gate.similarity.SimilarityUnavailableException;
import com.daquv.quvi.service.queryguard.gate.similarity.fingerprint.SqlNotFingerprintableException;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-10-29 #2551: 게이트가 읽지 못한 SQL 하나마다 ERROR 와 스택을 남겨 진짜 판정 인프라 장애가
 * 묻히고 ERROR 알림이 평범한 agent 출력에 울렸다. 읽히지 않는 SQL 은 스택 없는 WARN, 그 밖의 판정 실패는 스택 있는 ERROR.
 */
// 옆 클래스가 Spring 컨텍스트를 띄우면 LoggingSystem 이 logback 을 다시 초기화하며 appender 를 떼어 낸다.
@Isolated
class QueryGuardGateFailureLogTest {

    private final SimilarityService similarityService = mock(SimilarityService.class);
    private final QueryGuardSettingsResolver settingsResolver = mock(QueryGuardSettingsResolver.class);
    private final QueryGuardGateService service = new QueryGuardGateService(
            similarityService, mock(QueryGuardSqlLifecycleService.class), settingsResolver);

    private Logger logger;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        when(settingsResolver.enabledFor(any())).thenReturn(true);
        when(settingsResolver.responseTopK(any())).thenReturn(3);
        logger = (Logger) LoggerFactory.getLogger(QueryGuardGateService.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
    }

    @Test
    @DisplayName("읽히지 않는 SQL 은 차단하되 스택 없는 WARN 한 줄 — ERROR 가 아니다")
    void unfingerprintableSql_blocksWithWarnWithoutStack() {
        DbSource conn = ConnectionFixtures.createOracleConnection();
        when(similarityService.searchTopK(any(), anyInt()))
                .thenThrow(new SimilarityUnavailableException("판정 입력을 만들지 못했다",
                        new SqlNotFingerprintableException("지문을 뜰 수 없다", new IllegalStateException("parse"))));

        QueryGuardGateDecision decision = service.evaluate("SELEC broken", conn, "user1", "wf-1");

        assertThat(decision.getFailClosedReason()).isEqualTo(QueryGuardGateDecision.BLOCK_SIMILARITY_UNAVAILABLE);
        assertThat(appender.list).singleElement().satisfies(e -> {
            assertThat(e.getLevel()).isEqualTo(Level.WARN);
            assertThat(e.getThrowableProxy()).isNull();
        });
    }

    @Test
    @DisplayName("그 밖의 판정 실패는 스택 있는 ERROR 로 남는다")
    void otherSimilarityFailure_blocksWithErrorAndStack() {
        DbSource conn = ConnectionFixtures.createOracleConnection();
        when(similarityService.searchTopK(any(), anyInt())).thenThrow(new IllegalStateException("pool load failed"));

        QueryGuardGateDecision decision = service.evaluate("SELECT 1", conn, "user1", "wf-1");

        assertThat(decision.getFailClosedReason()).isEqualTo(QueryGuardGateDecision.BLOCK_SIMILARITY_UNAVAILABLE);
        assertThat(appender.list).singleElement().satisfies(e -> {
            assertThat(e.getLevel()).isEqualTo(Level.ERROR);
            assertThat(e.getThrowableProxy()).isNotNull();
        });
    }
}
