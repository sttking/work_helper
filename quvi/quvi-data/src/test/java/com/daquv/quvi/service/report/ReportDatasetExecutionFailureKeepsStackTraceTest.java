package com.daquv.quvi.service.report;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.canvas.CanvasRenderer;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService;
import com.daquv.quvi.service.user.UserRoleService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-10-29 보고서 dataset 실행이 NPE 로 실패해도 log 줄에 메시지(null)만 남아 어디서 났는지 알 수 없었다.
 * 잠그는 주장: 실행 실패의 WARN 줄은 예외를 실어 stack trace 를 남긴다.
 */
// log 를 붙잡으므로 옆 클래스와 같이 돌지 않는다 — logback 재초기화가 붙인 appender 를 떨어뜨린다.
@Isolated
class ReportDatasetExecutionFailureKeepsStackTraceTest {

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
    void failedExecutionLogsTheThrowableNotOnlyItsMessage() {
        when(dbConnectionService.defaultDbSourceForTurn("u1")).thenReturn(Optional.of(mock(DbSource.class)));
        when(federationQueryExecutor.executeShapedStreaming(anyString(), any(), any(), anyString(), anyString(), anyInt(), any()))
                .thenThrow(new NullPointerException());

        service.draftOf("<html></html>", "t", "u1",
                List.of(new ReportService.DraftDataset("SELECT a FROM t", "q", null)), 0);

        assertThat(appender.list)
                .filteredOn(e -> e.getLevel() == Level.WARN && e.getFormattedMessage().contains("dataset 실행 실패"))
                .singleElement()
                .satisfies(e -> assertThat(e.getThrowableProxy().getClassName())
                        .isEqualTo(NullPointerException.class.getName()));
    }
}
