package com.daquv.quvi.service.federation;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;

import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.core.read.ListAppender;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 조립 문장의 바깥 WITH 를 파서가 읽지 못해도 그 문장의 어느 토큰도 텍스트 로그에 남지 않는다. 파서는 멈춘
 * 자리의 토큰을 메시지에 되풀이하고 그 토큰은 조건 값일 수 있으므로, 실패 줄에는 예외 종류와 길이만 남는다.
 *
 * Rule: DM-I6
 */
@Isolated
class OuterWithParseFailureLogsNoTokenTest {

    /** 조건 값 뒤에 붙어 문장을 깨는 낱말 — 파서는 멈춘 자리의 이 조각을 메시지에 되풀이한다. */
    private static final String FRAGMENT = "ZxqLee";
    private static final String MALFORMED = "WITH prep AS (SELECT * FROM customers_1 WHERE name = 'Kim' " + FRAGMENT
            + " " + FRAGMENT + ") SELECT term FROM LOGISTIC_FIT((SELECT * FROM prep), y := 'churned', x := ['x1'])";

    private Logger logger;
    private Level levelBefore;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        appender = new ListAppender<>();
        appender.start();
        logger = (Logger) LoggerFactory.getLogger(OuterDefinitions.class);
        levelBefore = logger.getLevel();
        logger.setLevel(Level.DEBUG);
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
        logger.setLevel(levelBefore);
    }

    @Test
    void outerWithTheParserCannotReadLogsNoToken() {
        List<AssemblyFunctionCall> calls = AssemblyFunctionCall.find(MALFORMED);
        // 이 문장이 파서 메시지에 조각을 싣지 않게 되면 아래 단언은 아무것도 지키지 않는다 — 그때는 문장을 바꾼다.
        assertThatThrownBy(() -> SqlAst.parseOne(MALFORMED, Dialect.of("duckdb"))).hasMessageContaining(FRAGMENT);

        assertThat(OuterDefinitions.carry(MALFORMED, calls)).isEqualTo(calls);

        assertThat(lines()).as("읽지 못한 문장의 실패 줄").anyMatch(line -> line.contains("sqlLength="));
        assertThat(lines()).noneMatch(line -> line.contains(FRAGMENT));
    }

    // 실패 줄의 본문과, 붙은 예외가 있으면 그 메시지 사슬까지 — 스택 트레이스도 로그 파일에 그대로 찍힌다.
    private List<String> lines() {
        List<String> lines = new ArrayList<>();
        for (ILoggingEvent event : appender.list) {
            lines.add(event.getFormattedMessage());
            for (IThrowableProxy t = event.getThrowableProxy(); t != null; t = t.getCause()) {
                lines.add(String.valueOf(t.getMessage()));
            }
        }
        return lines;
    }
}
