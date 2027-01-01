package com.daquv.quvi.service.sql;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.daquv.quvi.config.filter.MdcFilter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

import java.sql.Statement;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

/**
 * Purpose: refactor-safety — 실행 시간 상한 초과로 statement 를 취소하는 WARN 은 문장을 건 스레드의 MDC(workflow·request)와
 * DB Source id·상한 초를 싣는다. 취소는 요청 문맥이 없는 watchdog 뒤에서 돌아, 문맥을 옮기지 않으면 그 WARN 을 어느 질문에도
 * 이을 수 없다.
 *
 * <p>{@code @Isolated}: 로그를 붙잡는다.
 */
@Isolated
class SqlExecutorTimeoutWarnContextTest {

    private Logger logger;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        logger = (Logger) LoggerFactory.getLogger(SqlExecutor.class);
        appender = new ListAppender<>() {
            @Override
            protected void append(ILoggingEvent event) {
                // MDC 는 처음 읽을 때 찍히므로 로그를 남긴 스레드에서 굳혀 둔다.
                event.prepareForDeferredProcessing();
                super.append(event);
            }
        };
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
        MDC.clear();
    }

    @Test
    @DisplayName("상한 초과 WARN 은 arm 한 스레드의 workflow·request 와 DB Source id·상한 초를 싣는다")
    void timeoutWarnCarriesArmingContext() throws Exception {
        SqlExecutor executor = new SqlExecutor(null, null, null, null, null, 600);
        Statement stmt = mock(Statement.class);
        CountDownLatch cancelled = new CountDownLatch(1);
        doAnswer(inv -> {
            cancelled.countDown();
            return null;
        }).when(stmt).cancel();

        try {
            MDC.put("workflowId", "wf-1");
            MDC.put(MdcFilter.REQUEST_ID_KEY, "req-1");
            executor.scheduleCancel(stmt, 42L, 10, TimeUnit.MILLISECONDS);
            MDC.clear();

            assertThat(cancelled.await(5, TimeUnit.SECONDS)).isTrue();
        } finally {
            executor.shutdownWatchdog();
        }

        assertThat(appender.list).filteredOn(e -> e.getLevel() == Level.WARN).singleElement().satisfies(e -> {
            assertThat(e.getFormattedMessage()).contains("600s").contains("dbSource=42");
            assertThat(e.getMDCPropertyMap())
                    .containsEntry("workflowId", "wf-1")
                    .containsEntry(MdcFilter.REQUEST_ID_KEY, "req-1");
        });
    }
}
