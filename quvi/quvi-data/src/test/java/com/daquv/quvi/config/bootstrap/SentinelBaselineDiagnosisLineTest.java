package com.daquv.quvi.config.bootstrap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;

import com.daquv.quvi.entity.SchedulerLock;
import com.daquv.quvi.repository.QueryGuardSchedulerLockRepository;
import com.daquv.quvi.repository.SchedulerLockRepository;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * Purpose: incident — 2026-11-01 (#2659): 기동만 심는 sentinel 행까지 "Liquibase 없이 설치한 배포다" 로 남겨,
 * 정상 Liquibase 배포의 첫 기동도 baseline 설치로 읽혔다. 그 진단은 changeset 이 심는 행(Document Index, Query Guard)이
 * 비었을 때만 붙는다.
 */
// 옆 클래스가 Spring 컨텍스트를 띄우면 logback 이 다시 초기화되며 붙인 ListAppender 가 떨어진다.
@Isolated
class SentinelBaselineDiagnosisLineTest {

    private static final String BASELINE_DIAGNOSIS = "Liquibase 없이 설치한 배포다";

    private Logger logger;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        logger = (Logger) LoggerFactory.getLogger(SchedulerLockSentinelInitializer.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
    }

    @Test
    void onlyChangesetSeededRowsCarryTheBaselineDiagnosis() {
        SchedulerLockRepository lockRepository = mock(SchedulerLockRepository.class);
        when(lockRepository.existsById(anyLong())).thenReturn(false);
        QueryGuardSchedulerLockRepository queryGuard = mock(QueryGuardSchedulerLockRepository.class);
        when(queryGuard.existsById(anyLong())).thenReturn(false);
        @SuppressWarnings("unchecked")
        ObjectProvider<QueryGuardSchedulerLockRepository> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(queryGuard);

        new SchedulerLockSentinelInitializer(lockRepository, provider).run(null);

        List<String> diagnosed = appender.list.stream()
                .map(ILoggingEvent::getFormattedMessage)
                .filter(m -> m.contains(BASELINE_DIAGNOSIS))
                .toList();
        assertThat(diagnosed).hasSize(2);
        assertThat(diagnosed).anySatisfy(m -> assertThat(m).contains("'" + SchedulerLock.LOCK_DOCUMENT_INDEX + "'"));
        assertThat(diagnosed).anySatisfy(m -> assertThat(m).contains("'query-guard'"));
        assertThat(appender.list).anySatisfy(e -> assertThat(e.getFormattedMessage())
                .contains("'" + SchedulerLock.LOCK_PROSPECTOR + "'")
                .doesNotContain(BASELINE_DIAGNOSIS));
    }
}
