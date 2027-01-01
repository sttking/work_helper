package com.daquv.quvi.service.report;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.report.DatasetInfo;
import com.daquv.quvi.dto.report.ReportDetailResponse;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.canvas.CanvasRenderer;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService;
import com.daquv.quvi.service.user.UserRoleService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 같은 사람이 같은 공유 보고서를 동시에 열어도 그 사람 칸은 한 번만 채워진다.
 * 화면은 첫 열람에 dataset 마다 행을 나란히 부르므로, 줄을 세우지 않으면 요청 수만큼 SQL 이 돌고 같은 칸을 동시에 지우고 쓴다.
 */
class SharedReportViewerFillRunsOnceTest {

    private static final Long REPORT_ID = 31L;
    private static final String OWNER = "owner1";
    private static final String VIEWER = "viewer1";
    private static final Long UNIVERSE = 10L;

    @Test
    void concurrentOpeningsOfTheSameReportRunItsStatementOnce() throws Exception {
        ReportCrudService crudService = mock(ReportCrudService.class);
        ReportDataStorageService dataStorageService = mock(ReportDataStorageService.class);
        DbSourceService dbSourceService = mock(DbSourceService.class);
        SavedSqlBindingService savedSqlBindingService = mock(SavedSqlBindingService.class);
        FederationQueryExecutor executor = mock(FederationQueryExecutor.class);
        ReportService service = new ReportService(
                savedSqlBindingService, crudService, dataStorageService,
                mock(CanvasRenderer.class), new ObjectMapper(), mock(ReportWorkflowTracker.class),
                mock(ReportSavedSqlCoordinator.class),
                ReportDatasetSourceStubs.defaultingTo(dbSourceService, savedSqlBindingService),
                mock(RefreshPolicyStore.class), ReportRunnerStubs.runnerOver(executor, dataStorageService),
                mock(ReportDocumentRecorder.class),
                new ReportDatasetMasker(mock(UserRoleService.class)),
                mock(ReportAttachmentRows.class));

        DatasetInfo ds = new DatasetInfo();
        ds.setLabel("dataset");
        ds.setSqlQuery("SELECT 1");
        when(crudService.getDatasetFields(REPORT_ID, ReportActor.owner(VIEWER))).thenReturn(
                ReportDetailResponse.builder()
                        .reportId(REPORT_ID)
                        .datasetsJson(new ObjectMapper().writeValueAsString(List.of(ds)))
                        .build());
        when(dbSourceService.defaultDbSourceForTurn(OWNER, UNIVERSE)).thenReturn(Optional.of(mock(DbSource.class)));

        // 저장소처럼 군다 — 채워진 뒤에만 "지금 문장의 행이 있다"고 답한다.
        AtomicBoolean filled = new AtomicBoolean();
        when(dataStorageService.hasFreshViewerSnapshot(eq(REPORT_ID), eq(VIEWER), anyString()))
                .thenAnswer(inv -> filled.get());
        doAnswer(inv -> {
            filled.set(true);
            return null;
        }).when(dataStorageService).saveDatasetsForViewer(eq(REPORT_ID), eq(VIEWER), anyString(), any(), any());

        // 실행은 다른 요청이 실행에 들어오기를 잠시 기다린다 — 줄 세우지 않으면 두 요청이 여기서 만난다.
        AtomicInteger runs = new AtomicInteger();
        CountDownLatch bothRunning = new CountDownLatch(2);
        SqlResult rows = new SqlResult(List.of(new ColumnHeader("c", ColumnType.VARCHAR)),
                List.<Object[]>of(new Object[]{"x"}));
        when(executor.executeShapedStreaming(eq("SELECT 1"), any(), any(), anyString(), eq(VIEWER), anyInt(), any()))
                .thenAnswer(inv -> {
                    runs.incrementAndGet();
                    bothRunning.countDown();
                    bothRunning.await(1, TimeUnit.SECONDS);
                    return ReportRunnerStubs.streams(
                            new FederationQueryExecutor.ShapedExecution(rows, false, Set.of())).answer(inv);
                });

        Report report = mock(Report.class);
        when(report.getReportId()).thenReturn(REPORT_ID);
        when(report.getUserId()).thenReturn(OWNER);
        when(report.getUniverseId()).thenReturn(UNIVERSE);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch start = new CountDownLatch(1);
            Future<?> first = pool.submit(() -> {
                start.await();
                service.ensureViewerSnapshot(report, VIEWER, false);
                return null;
            });
            Future<?> second = pool.submit(() -> {
                start.await();
                service.ensureViewerSnapshot(report, VIEWER, false);
                return null;
            });
            start.countDown();
            first.get(10, TimeUnit.SECONDS);
            second.get(10, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        assertThat(runs.get())
                .as("나란히 온 두 번째 요청은 앞 요청이 채운 칸을 읽는다 — 다시 돌리면 고객 DB 부하가 요청 수만큼 곱해진다")
                .isEqualTo(1);
    }
}
