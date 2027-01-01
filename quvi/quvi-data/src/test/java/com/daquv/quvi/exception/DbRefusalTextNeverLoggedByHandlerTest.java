package com.daquv.quvi.exception;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.daquv.quvi.dto.common.ErrorResponse;
import com.daquv.quvi.exception.agent.FatalAgentException;
import com.daquv.quvi.service.federation.FederationQueryExecutor.FederationException;
import com.daquv.quvi.service.federation.federationsql.FederationSqlRunner;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.sql.SQLSyntaxErrorException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 요청을 끝내는 오류 처리기는 DB 가 문장을 거부한 원문(드라이버·DB Proxy 가 실어 온 것)을 텍스트 로그에
 * 싣지 않는다. DB 오류는 문장 조각과 조건 값을 되풀이하므로 실패 줄에는 오류 ID·status·원문 길이·SQLState 만 남고, 스택도
 * 남기지 않는다(스택은 cause 의 메시지를 함께 찍는다).
 *
 * Rule: DM-I6
 */
@Isolated
class DbRefusalTextNeverLoggedByHandlerTest {

    /** DB 가 오류 문구에 되풀이한 조건 값 — 로그 어디에도 나오면 안 된다. */
    private static final String FRAGMENT = "ZxqLee";
    private static final String RAW_ERROR = "syntax error at or near \"" + FRAGMENT + "\": WHERE name = '" + FRAGMENT + "'";

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();
    private Logger logger;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        logger = (Logger) LoggerFactory.getLogger(GlobalExceptionHandler.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
    }

    @Test
    void statementTheDbRefusedLogsLengthAndSqlStateButNotItsText() {
        String detail = "Query Execution Failed: " + RAW_ERROR;
        StatementRefusedException refused = new StatementRefusedException(detail,
                new SQLSyntaxErrorException(RAW_ERROR, "42601", 7));

        ResponseEntity<ErrorResponse<Void>> response = handler.handleBusinessException(refused);

        // 사람이 쓴 문장의 거부는 원문이 고칠 단서라 본문에는 그대로 간다 — 로그에서만 빠진다.
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(response.getBody().getMessage()).contains(FRAGMENT);
        assertThat(appender.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getThrowableProxy()).isNull();
            assertThat(event.getFormattedMessage()).contains("chars=" + detail.length(), "sqlState=42601")
                    .doesNotContain(FRAGMENT);
        });
    }

    @Test
    void dbProxyQueryFailureLogsNoErrorText() {
        handler.handleBusinessException(new BusinessException(ExceptionMessage.PROXY_QUERY_FAILED,
                "SQL 문법 오류입니다. (DB Proxy 응답: " + RAW_ERROR + ")"));

        assertThat(appender.list).singleElement().satisfies(event -> {
            assertThat(event.getThrowableProxy()).isNull();
            assertThat(event.getFormattedMessage()).doesNotContain(FRAGMENT);
        });
    }

    @Test
    void productStatementRefusalTurnedServerErrorStaysErrorWithoutText() {
        StatementRefusedException refused = new StatementRefusedException("Query Execution Failed: " + RAW_ERROR,
                new SQLSyntaxErrorException(RAW_ERROR, "42601", 7));

        handler.handleBusinessException(
                new BusinessException(ExceptionMessage.BROWSE_QUERY_FAILED, refused.getMessage(), refused));

        assertThat(appender.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.ERROR);
            assertThat(event.getThrowableProxy()).isNull();
            assertThat(event.getFormattedMessage()).doesNotContain(FRAGMENT);
        });
    }

    @Test
    void aPieceOfASplitStatementTheDbRefusedLogsSqlStateButNotItsText() {
        handler.handleBusinessException(new FederationSqlRunner.ExtractionRefused("수집 쿼리 를 실행할 수 없습니다: " + RAW_ERROR,
                new FederationException(FederationException.Kind.EXTRACTION_FAILED, RAW_ERROR,
                        new StatementRefusedException(RAW_ERROR, new SQLSyntaxErrorException(RAW_ERROR, "42601", 7)))));

        assertThat(appender.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getThrowableProxy()).isNull();
            assertThat(event.getFormattedMessage()).contains("sqlState=42601").doesNotContain(FRAGMENT);
        });
    }

    @Test
    void agentFailureWrappingADbRefusalLogsNoText() {
        handler.handleAgentException(new FatalAgentException("tool 실패",
                new StatementRefusedException("Query Execution Failed: " + RAW_ERROR,
                        new SQLSyntaxErrorException(RAW_ERROR, "42601", 7))));

        assertThat(appender.list).singleElement().satisfies(event -> {
            assertThat(event.getThrowableProxy()).isNull();
            assertThat(event.getFormattedMessage()).doesNotContain(FRAGMENT);
        });
    }
}
