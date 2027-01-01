package com.daquv.quvi.service.sql.analyze;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;

import com.daquv.quvi.dto.query.SqlExecutionOption;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlRequest;
import com.daquv.quvi.service.sql.StatementTargetResolver;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.access.AccessShaping;
import com.daquv.quvi.service.sql.access.AccessShapingFixtures;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.sqlast.dialect.Dialect;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.core.read.ListAppender;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — agent 문장을 읽지 못해도 그 문장의 어느 토큰도 텍스트 로그에 남지 않는다. 파서는 멈춘 자리의
 * 토큰을 메시지에 되풀이하고 그 토큰은 조건 값일 수 있으므로, 실패 줄에는 예외 종류와 길이(또는 오류 건수)만 남는다.
 *
 * Rule: DM-I6
 */
@Isolated
class StatementParseFailureLogsNoTokenTest {

    /** 조건 값 뒤에 붙어 문장을 깨는 낱말 — 파서는 "'ZxqLee' 부터 읽지 못했다" 처럼 이 조각을 되풀이한다. */
    private static final String FRAGMENT = "ZxqLee";
    private static final String MALFORMED = "SELECT * FROM customers WHERE name = 'Kim' " + FRAGMENT + " " + FRAGMENT;

    private final List<Logger> loggers = new ArrayList<>();
    private final List<Level> levelsBefore = new ArrayList<>();
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        appender = new ListAppender<>();
        appender.start();
        for (Class<?> type : List.of(SqlAnalyzer.class, SemanticRewrite.class,
                AccessShaper.class, AccessShapingService.class, SemanticSqlGateway.class)) {
            Logger logger = (Logger) LoggerFactory.getLogger(type);
            loggers.add(logger);
            levelsBefore.add(logger.getLevel());
            logger.setLevel(Level.DEBUG);
            logger.addAppender(appender);
        }
    }

    @AfterEach
    void tearDown() {
        for (int i = 0; i < loggers.size(); i++) {
            loggers.get(i).detachAppender(appender);
            loggers.get(i).setLevel(levelsBefore.get(i));
        }
    }

    @Test
    void analysisOfMalformedStatementLogsNoToken() {
        SqlAnalyzer.Analysis analysis = SqlAnalyzer.analyze(MALFORMED, "postgres", Map.of(), true);

        assertThat(analysis.valid()).isFalse();
        assertFailureLoggedWithoutFragment();
    }

    @Test
    void reparseOfRewrittenStatementLogsNoToken() {
        assertThat(SemanticRewrite.reparse(MALFORMED, Dialect.of("postgres"))).isNull();

        assertFailureLoggedWithoutFragment();
    }

    @Test
    void nameResolutionOfMalformedStatementLogsNoToken() {
        SemanticSqlGateway.Rewritten result = ExecutableSqlFixtures.gateway().rewrite(SemanticSqlRequest.builder()
                .sql(MALFORMED).dialect("postgres").analysis(new SqlAnalysisService(null, "postgres")).logCtx("pred")
                .build());

        assertThat(result.sql()).isEqualTo(MALFORMED);
        assertThat(lines()).anyMatch(line -> line.contains("analyze_sql 실패"));
        assertFailureLoggedWithoutFragment();
    }

    @Test
    void accessShapingOfMalformedStatementLogsNoToken() {
        AccessShaper.ShapeResult result = AccessShaper.shape(MALFORMED, "postgres", Map.of());

        assertThat(result.isRejected()).isTrue();
        assertThat(result.getReason()).as("agent 에게 돌아가는 거부 사유는 파서 메시지를 그대로 싣는다").contains(FRAGMENT);
        assertFailureLoggedWithoutFragment();
    }

    @Test
    void accessShapingServiceRejectionOfMalformedStatementLogsNoToken() {
        AccessShaper shaper = mock(AccessShaper.class);
        when(shaper.hasAccessRules()).thenReturn(true);
        when(shaper.applyAccessRules(any(), any(), any()))
                .thenReturn(AccessShaper.shape(MALFORMED, "postgres", Map.of()));

        AccessShaping shaping = AccessShapingFixtures.sameSource().shape(
                MALFORMED, shaper, DbSource.builder().id(1L).build(), SqlExecutionOption.EXECUTE, "t");

        assertThat(shaping.rejected()).isTrue();
        assertThat(lines()).anyMatch(line -> line.contains("RLS 거부"));
        assertFailureLoggedWithoutFragment();
    }

    @Test
    void readOnlyVerdictOfMalformedStatementLogsNoToken() {
        SemanticSqlGateway.Rewritten rewritten = new SemanticSqlGateway.Rewritten(MALFORMED, null, List.of(),
                List.of(), Map.of(), Map.of(), Set.of(), null, null,
                new StatementTargetResolver.Target(null, null, "postgres", new SqlAnalysisService(null, "postgres")));

        SemanticSqlGateway.Executable executable = ExecutableSqlFixtures.gateway()
                .toExecutable(rewritten, SemanticSqlRequest.builder().sql(MALFORMED).logCtx("t").build());

        assertThat(executable.compileError()).as("agent 에게 돌아가는 거부 사유는 파서 메시지를 그대로 싣는다")
                .contains(FRAGMENT);
        assertThat(lines()).anyMatch(line -> line.contains("읽기 전용 판정 거부"));
        assertFailureLoggedWithoutFragment();
    }

    private void assertFailureLoggedWithoutFragment() {
        assertThat(lines()).as("읽지 못한 문장의 실패 줄").anyMatch(line -> line.contains("sqlLength=")
                || line.contains("sqlChars="));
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
