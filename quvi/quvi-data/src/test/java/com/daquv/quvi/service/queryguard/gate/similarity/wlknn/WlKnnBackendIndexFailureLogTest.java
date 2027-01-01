package com.daquv.quvi.service.queryguard.gate.similarity.wlknn;

import com.daquv.quvi.service.queryguard.gate.similarity.SafePoolEntry;
import com.daquv.quvi.service.queryguard.gate.similarity.SimilarityIndex;
import com.daquv.quvi.sqlast.dialect.Dialect;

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

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-11-23 #7272: pool 항목 색인이 읽히지 않는 SQL 이 아닌 결함으로 실패해도 메시지 한 줄 WARN 만
 * 남아 스택 없이 "안 읽히는 SQL" 처럼 보였다. 읽히지 않는 SQL 은 스택 없는 WARN, 그 밖의 실패는 스택 있는 ERROR.
 */
// 옆 클래스가 Spring 컨텍스트를 띄우면 LoggingSystem 이 logback 을 다시 초기화하며 appender 를 떼어 낸다.
@Isolated
class WlKnnBackendIndexFailureLogTest {

    private static final Dialect POSTGRES = Dialect.of("postgres");

    private final WlKnnBackend wlknn = new WlKnnBackend();

    private Logger logger;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        logger = (Logger) LoggerFactory.getLogger(WlKnnBackend.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
    }

    @Test
    @DisplayName("읽히지 않는 pool 항목은 스택 없는 WARN 으로 건너뛴다")
    void unreadableEntry_warnsWithoutStack() {
        SimilarityIndex index = wlknn.build(List.of(new SafePoolEntry(7L, "SELECT FROM WHERE )(")), POSTGRES);

        assertThat(index.size()).isZero();
        assertThat(appender.list).singleElement().satisfies(e -> {
            assertThat(e.getLevel()).isEqualTo(Level.WARN);
            assertThat(e.getThrowableProxy()).isNull();
        });
    }

    @Test
    @DisplayName("색인 중 그 밖의 실패는 스택 있는 ERROR 로 남기고 나머지 항목은 싣는다")
    void unexpectedFailure_logsErrorWithStackAndKeepsGoing() {
        SafePoolEntry defective = mock(SafePoolEntry.class);
        when(defective.physicalSql()).thenThrow(new IllegalStateException("defect"));
        SafePoolEntry ok = new SafePoolEntry(1L, "SELECT o.id FROM orders o WHERE o.status = 'P'");

        SimilarityIndex index = wlknn.build(List.of(defective, ok), POSTGRES);

        assertThat(index.size()).isEqualTo(1);
        assertThat(appender.list).singleElement().satisfies(e -> {
            assertThat(e.getLevel()).isEqualTo(Level.ERROR);
            assertThat(e.getThrowableProxy()).isNotNull();
        });
    }
}
