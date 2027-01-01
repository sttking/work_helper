package com.daquv.quvi.service.notification;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.StatementRefusedException;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.federation.FederationQueryExecutor.FederationException;
import com.daquv.quvi.service.federation.federationsql.FederationSqlRunner;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.LoggerFactory;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Notification 조건 확인이 DB 에게 거부당하면, 그 거부 원문은 텍스트 로그에 남지 않는다. DB 오류는 문장
 * 조각과 조건 값을 되풀이하므로 실패 줄에는 원문 길이와 SQLState 만 남고, 원문은 부른 쪽에 돌려주는 확인 결과에만 간다.
 * federation 조합 오류는 행의 원본 값을 되풀이하므로 원문이 로그에도 확인 결과에도 남지 않는다.
 *
 * Rule: DM-I6
 */
@Isolated
class NotificationConditionCheckLogsNoDbRefusalTextTest {

    private static final String FRAGMENT = "ZxqLee";
    private static final String RAW_ERROR = "syntax error at or near \"" + FRAGMENT + "\": WHERE name = '" + FRAGMENT + "'";
    private static final String SQL = "SELECT id FROM customer WHERE name = '" + FRAGMENT + "'";
    private static final Long BINDING = 3L;

    private final Logger logger = (Logger) LoggerFactory.getLogger(NotificationConditionRunner.class);
    private Level levelBefore;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        appender = new ListAppender<>();
        appender.start();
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
    void aConditionTheDbRefusedLogsLengthAndSqlStateButNotItsText() {
        StatementRefusedException failure = new StatementRefusedException(RAW_ERROR,
                new SQLException(RAW_ERROR, "42601"));

        NotificationConditionRunner.Check check = runnerFailingWith(failure).check("alice", SQL, BINDING, false);

        assertThat(check.failure()).contains(FRAGMENT);
        List<String> lines = new ArrayList<>();
        for (ILoggingEvent event : appender.list) {
            assertThat(event.getThrowableProxy()).isNull();
            lines.add(event.getFormattedMessage());
        }
        assertThat(lines).anyMatch(line -> line.contains("chars=" + RAW_ERROR.length()) && line.contains("sqlState=42601"))
                .noneMatch(line -> line.contains(FRAGMENT));
    }

    static Stream<RuntimeException> assemblyFailures() {
        FederationException raw = new FederationException(FederationException.Kind.ASSEMBLY_FAILED,
                "Conversion Error: Could not convert string '" + FRAGMENT + "' to INT32");
        return Stream.of(raw,
                new FederationSqlRunner.AssemblyFailed("이 SQL 를 실행할 수 없습니다: " + raw.getMessage(), raw),
                // Masking 이 걸린 컬럼을 읽은 조합 — 문구에서는 값을 걷었어도 cause 에 원문이 남아 있다.
                new FederationSqlRunner.AssemblyFailed("이 SQL 의 조합이 실패했습니다 (Conversion Error).", raw));
    }

    @ParameterizedTest
    @MethodSource("assemblyFailures")
    void anAssemblyFailureLogsItsTypeUnderTheShownIdButNotItsText(RuntimeException failure) {
        NotificationConditionRunner.Check check = runnerFailingWith(failure).check("alice", SQL, BINDING, false);

        assertThat(check.failure()).startsWith(NotificationConditionRunner.UNEXPECTED_FAILURE).doesNotContain(FRAGMENT);
        String shownId = check.failure().replaceAll(".*오류 ID: (.*)\\)", "$1");
        assertThat(appender.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.ERROR);
            assertThat(event.getThrowableProxy()).isNull();
            assertThat(event.getFormattedMessage()).contains(shownId, "errorType=Conversion").doesNotContain(FRAGMENT);
        });
    }

    private static NotificationConditionRunner runnerFailingWith(RuntimeException failure) {
        DbSource connection = mock(DbSource.class);
        DbSourceService dbSources = mock(DbSourceService.class);
        when(dbSources.dbSourceForTurn("alice", BINDING)).thenReturn(Optional.of(connection));
        FederationQueryExecutor executor = mock(FederationQueryExecutor.class);
        when(executor.executeShapedStreaming(eq(SQL), eq(connection), anyString(), eq("alice"), anyInt(), any()))
                .thenThrow(failure);
        return new NotificationConditionRunner(dbSources, executor);
    }
}
