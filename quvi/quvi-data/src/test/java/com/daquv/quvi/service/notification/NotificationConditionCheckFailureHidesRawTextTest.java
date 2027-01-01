package com.daquv.quvi.service.notification;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.StatementRefusedException;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.federation.FederationQueryExecutor.FederationException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

import java.sql.SQLException;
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
 * Purpose: invariant — Notification 조건 확인이 서버 사건으로 실패하면 정해진 문구와 오류 ID 만 돌려주고, 원문은 그 ID 를 단 ERROR
 * 줄에만 남는다. 조건을 쓴 사람이 고칠 거절 — DB 의 문장 거부, 제품이 쓴 거절 — 은 그 문장 그대로다.
 *
 * Rule: SS-I9
 */
@Isolated
class NotificationConditionCheckFailureHidesRawTextTest {

    private static final String RAW = "Connection to 10.0.3.7:5432 refused (pool HikariPool-7)";
    private static final String SQL = "SELECT id FROM customer";
    private static final Long BINDING = 3L;

    private final Logger logger = (Logger) LoggerFactory.getLogger(NotificationConditionRunner.class);
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        MDC.remove("workflowId");
        MDC.put("requestId", "req-condition-1");
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
        MDC.remove("requestId");
    }

    static Stream<RuntimeException> serverIncidents() {
        return Stream.of(
                new IllegalStateException(RAW),
                new BusinessException(ExceptionMessage.DB_CONNECTION_FAILED, RAW),
                new BusinessException(ExceptionMessage.EXTERNAL_SERVICE_ERROR, RAW),
                new FederationException(FederationException.Kind.EXTRACTION_FAILED, RAW),
                new StatementRefusedException("Query Execution Failed: " + RAW, new SQLException(RAW, "08006")));
    }

    @ParameterizedTest
    @MethodSource("serverIncidents")
    void aServerIncidentShowsFixedWordingAndTheIdOfTheLogLineHoldingTheRawText(RuntimeException failure) {
        assertThat(failureShownFor(failure))
                .isEqualTo(NotificationConditionRunner.UNEXPECTED_FAILURE + " (오류 ID: req-condition-1)");
        assertThat(appender.list).anySatisfy(line -> {
            assertThat(line.getLevel()).isEqualTo(Level.ERROR);
            assertThat(line.getFormattedMessage()).contains("req-condition-1");
            assertThat(ThrowableProxyUtil.asString(line.getThrowableProxy())).contains(RAW);
        });
    }

    @Test
    void outsideARequestTheShownIdIsTheOneOnTheLogLine() {
        MDC.remove("requestId");

        String shown = failureShownFor(new IllegalStateException(RAW));

        assertThat(shown).doesNotContain("10.0.3.7").matches(".* \\(오류 ID: [0-9a-f-]{36}\\)");
        String id = shown.substring(shown.length() - 37, shown.length() - 1);
        assertThat(appender.list).anyMatch(line -> line.getFormattedMessage().contains(id));
    }

    static Stream<RuntimeException> refusals() {
        return Stream.of(
                new StatementRefusedException("column \"amt\" does not exist", new SQLException("no column", "42703")),
                new BusinessException(ExceptionMessage.PROXY_QUERY_FAILED, "column \"amt\" does not exist"),
                new FederationException(FederationException.Kind.GATE_BLOCKED, "Query Guard 가 막았습니다"));
    }

    @ParameterizedTest
    @MethodSource("refusals")
    void aRefusalTheAuthorCanFixKeepsItsSentence(RuntimeException refusal) {
        assertThat(failureShownFor(refusal)).isEqualTo(refusal.getMessage());
    }

    private static String failureShownFor(RuntimeException failure) {
        DbSource connection = mock(DbSource.class);
        DbSourceService dbSources = mock(DbSourceService.class);
        when(dbSources.dbSourceForTurn("user1", BINDING)).thenReturn(Optional.of(connection));
        FederationQueryExecutor executor = mock(FederationQueryExecutor.class);
        when(executor.executeShapedStreaming(eq(SQL), eq(connection), anyString(), eq("user1"), anyInt(), any()))
                .thenThrow(failure);
        return new NotificationConditionRunner(dbSources, executor).check("user1", SQL, BINDING, false).failure();
    }
}
