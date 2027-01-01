package com.daquv.quvi.service.report;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.StatementRefusedException;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.canvas.CanvasRenderer;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.federation.FederationQueryExecutor.FederationException;
import com.daquv.quvi.service.federation.federationsql.FederationSqlRunner;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService;
import com.daquv.quvi.service.user.UserRoleService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;

import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 보고서 dataset 의 문장을 DB(DB Proxy·소스가 갈린 문장의 조각과 조합 포함)가 거부하면, 그 거부 원문은 텍스트
 * 로그에 남지 않는다. DB 오류는 문장 조각과 조건 값을 되풀이하므로 실패 줄에는 원문 길이·SQLState·원인 type 만 남고, cause 의
 * 메시지를 함께 찍는 stack 도 싣지 않는다.
 *
 * Rule: DM-I6
 */
// log 를 붙잡으므로 옆 클래스와 같이 돌지 않는다 — logback 재초기화가 붙인 appender 를 떨어뜨린다.
@Isolated
class ReportDatasetExecutionLogsNoDbRefusalTextTest {

    /** DB 가 오류 문구에 되풀이한 조건 값 — 로그 어디에도 나오면 안 된다. */
    private static final String FRAGMENT = "ZxqLee";
    private static final String RAW_ERROR = "syntax error at or near \"" + FRAGMENT + "\": WHERE name = '" + FRAGMENT + "'";

    private final DbSourceService dbConnectionService = mock(DbSourceService.class);
    private final FederationQueryExecutor federationQueryExecutor = mock(FederationQueryExecutor.class);
    private final ReportDataStorageService dataStorageService = mock(ReportDataStorageService.class);

    private ReportService service;
    private Logger logger;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        service = new ReportService(
                mock(SavedSqlBindingService.class), mock(ReportCrudService.class), dataStorageService,
                mock(CanvasRenderer.class), new ObjectMapper(), mock(ReportWorkflowTracker.class),
                mock(ReportSavedSqlCoordinator.class), ReportDatasetSourceStubs.defaultingTo(dbConnectionService),
                mock(RefreshPolicyStore.class), ReportRunnerStubs.runnerOver(federationQueryExecutor, dataStorageService),
                mock(ReportDocumentRecorder.class), new ReportDatasetMasker(mock(UserRoleService.class)),
                mock(ReportAttachmentRows.class));
        logger = (Logger) LoggerFactory.getLogger(ReportService.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
    }

    @Test
    void aStatementTheDbRefusedLogsLengthAndSqlStateButNotItsText() {
        String detail = "Query Execution Failed: " + RAW_ERROR;

        String line = failureLineOf(new StatementRefusedException(detail, new SQLException(RAW_ERROR, "42601")));

        assertThat(line).contains("chars=" + detail.length(), "sqlState=42601",
                "causes=StatementRefusedException<SQLException").doesNotContain(FRAGMENT);
    }

    @Test
    void aRefusalTheDbProxyCarriedIsNotLogged() {
        assertThat(failureLineOf(new BusinessException(ExceptionMessage.PROXY_QUERY_FAILED, RAW_ERROR)))
                .doesNotContain(FRAGMENT);
    }

    @Test
    void aSplitStatementsFailureIsNotLogged() {
        // 조각의 거부는 cause 없이 메시지에만 실려 오고, 조합의 실패는 substrate 의 원문을 싣는다.
        assertThat(failureLineOf(new BusinessException(ExceptionMessage.INVALID_INPUT, RAW_ERROR)))
                .doesNotContain(FRAGMENT);
        appender.list.clear();
        assertThat(failureLineOf(new FederationSqlRunner.AssemblyFailed(RAW_ERROR,
                new FederationException(FederationException.Kind.ASSEMBLY_FAILED, RAW_ERROR)))).doesNotContain(FRAGMENT);
    }

    private String failureLineOf(RuntimeException failure) {
        when(dbConnectionService.defaultDbSourceForTurn("u1")).thenReturn(Optional.of(mock(DbSource.class)));
        doThrow(failure).when(federationQueryExecutor)
                .executeShapedStreaming(anyString(), any(), any(), any(), anyString(), anyInt(), any());

        service.draftOf("<html></html>", "t", "u1",
                List.of(new ReportService.DraftDataset("SELECT a FROM t WHERE name = '" + FRAGMENT + "'", "q", null)), 0);

        assertThat(appender.list).allSatisfy(e -> {
            assertThat(e.getThrowableProxy()).isNull();
            assertThat(e.getFormattedMessage()).doesNotContain(FRAGMENT);
        });
        return appender.list.stream().map(ILoggingEvent::getFormattedMessage)
                .filter(m -> m.contains("dataset 실행 실패")).findFirst().orElseThrow();
    }
}
