package com.daquv.quvi.util;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.LoggingEvent;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — ring 에 들어가는 한 항목은 로그 이벤트 하나이고, 예외가 딸리면 원인 예외가 머리 줄 바로 뒤에 온다.
 * 바깥 예외부터 적으면 항목 상한이 원인을 잘라 버린다.
 *
 * Rule: OBS-I10
 */
class RingBufferLogAppenderTest {

    @Test
    void anEventWithAnExceptionStartsWithItsRootCauseAndFramesAreLimited() {
        RingBufferLogAppender appender = startedAppender();
        Exception wrapped = new IllegalStateException("query failed",
                new RuntimeException("pool exhausted", new SQLException("relation \"t\" does not exist")));

        String entry = appender.render(event(wrapped));

        String[] lines = entry.split("\n");
        assertThat(lines[0]).endsWith("ERROR boom");
        assertThat(lines[1]).contains("java.sql.SQLException: relation \"t\" does not exist");
        assertThat(entry.indexOf("SQLException")).isLessThan(entry.indexOf("pool exhausted"));
        assertThat(entry.indexOf("pool exhausted")).isLessThan(entry.indexOf("query failed"));
        assertThat(entry.lines().filter(l -> l.strip().startsWith("at ")).count())
                .isLessThanOrEqualTo(3L * RingBufferLogAppender.FRAMES_PER_THROWABLE);
        assertThat(entry).doesNotEndWith("\n");
    }

    @Test
    void anEventWithoutAnExceptionIsItsOneLine() {
        assertThat(startedAppender().render(event(null))).isEqualTo("ERROR boom");
    }

    private static RingBufferLogAppender startedAppender() {
        RingBufferLogAppender appender = new RingBufferLogAppender();
        appender.setContext(new LoggerContext());
        appender.setSourceName("ring-appender-test");
        appender.setPattern("%level %msg%n");
        appender.start();
        return appender;
    }

    private static LoggingEvent event(Throwable t) {
        LoggerContext context = new LoggerContext();
        Logger logger = context.getLogger("test");
        return new LoggingEvent(Logger.class.getName(), logger, Level.ERROR, "boom", t, null);
    }
}
