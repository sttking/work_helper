package com.daquv.quvi.service.report;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.report.DatasetInfo;
import com.daquv.quvi.dto.report.ReportDetailResponse;
import com.daquv.quvi.dto.report.SqlEditPreviewRequest;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.savedsql.FormatFieldResolver;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * invariant: 데이터셋의 SQL 수정 검사는 고친 SQL 을 저장하면 박힐 좌표에서 돈다 — Universe 의 기본 좌표도, 수정을 적용하면
 * 놓게 되는 기존 Saved SQL 의 좌표도 아니라 그 SQL 이 처음 돈 turn 이나 읽는 테이블이 가리키는 소스다.
 */
class ReportSqlEditServiceTest {

    private static final String OWNER = "owner";
    private static final String ACTOR = "actor";
    private static final String NEW_SQL = "select 1 from other_source_table";

    private final ReportCrudService crudService = mock(ReportCrudService.class);
    private final ReportService reportService = mock(ReportService.class);
    private final ReportWorkflowTracker workflowTracker = mock(ReportWorkflowTracker.class);
    private final ReportDatasetSource datasetSource = mock(ReportDatasetSource.class);
    private final ReportDatasetRunner datasetRunner = mock(ReportDatasetRunner.class);
    private final ReportDataStorageService dataStorageService = mock(ReportDataStorageService.class);
    private final SavedSqlBindingService savedSqlBindingService = mock(SavedSqlBindingService.class);

    @Test
    void datasetWithoutSavedSql_isCheckedAtTheCoordinateSavingWouldRecord() {
        DbSource recorded = mock(DbSource.class);
        DatasetInfo current = new DatasetInfo();
        current.setSqlQuery("select 1");
        current.setSourceWorkflowId("wf-1");
        current.setSourceIndex(2);
        wire(current);
        AtomicReference<DatasetInfo> asked = new AtomicReference<>();
        when(datasetSource.forRun(any(), eq(ACTOR))).thenAnswer(inv -> {
            asked.set(inv.getArgument(0));
            return Optional.of(recorded);
        });
        AtomicReference<DbSource> ranAt = new AtomicReference<>();
        when(datasetRunner.run(anyString(), any(), anyString(), eq(ACTOR))).thenAnswer(inv -> {
            ranAt.set(inv.getArgument(1));
            throw new IllegalStateException("stop after the target is chosen");
        });

        assertThatThrownBy(() -> service().preview(request(), ACTOR, false))
                .isInstanceOf(BusinessException.class);

        assertThat(ranAt.get()).isSameAs(recorded);
        assertThat(asked.get().getSqlQuery()).isEqualTo(NEW_SQL);
        assertThat(asked.get().getSourceWorkflowId()).isEqualTo("wf-1");
        assertThat(asked.get().getSourceIndex()).isEqualTo(2);
    }

    @Test
    void datasetWithSavedSql_isCheckedAtTheCoordinateSavingWouldRecord_notTheOldSavedSqls() {
        DbSource old = mock(DbSource.class);
        DbSource recorded = mock(DbSource.class);
        DatasetInfo current = new DatasetInfo();
        current.setSqlQuery("select 1");
        current.setBookmarkId(7L);
        current.setSourceWorkflowId("wf-1");
        current.setSourceIndex(2);
        wire(current);
        when(savedSqlBindingService.resolveExecutionTarget(eq(7L), anyString())).thenReturn(old);
        AtomicReference<DatasetInfo> asked = new AtomicReference<>();
        when(datasetSource.forRun(any(), eq(ACTOR))).thenAnswer(inv -> {
            asked.set(inv.getArgument(0));
            return Optional.of(recorded);
        });
        AtomicReference<DbSource> ranAt = new AtomicReference<>();
        when(datasetRunner.run(anyString(), any(), anyString(), eq(ACTOR))).thenAnswer(inv -> {
            ranAt.set(inv.getArgument(1));
            throw new IllegalStateException("stop after the target is chosen");
        });

        assertThatThrownBy(() -> service().preview(request(), ACTOR, false))
                .isInstanceOf(BusinessException.class);

        assertThat(ranAt.get()).isSameAs(recorded);
        assertThat(asked.get().getSqlQuery()).isEqualTo(NEW_SQL);
        assertThat(asked.get().getBookmarkId()).isNull();
    }

    // incident (#2551): 검사 실행이 무엇으로 실패하든 INVALID_INPUT 으로 나가 server log 에서 SQL 오타와 인프라 장애가
    // 구별되지 않았고 stack trace 도 남지 않았다 — 원인이 이어져야 handler 가 stack trace 를 남긴다.
    @Test
    void executionFailure_keepsItsCause() {
        DatasetInfo current = new DatasetInfo();
        current.setSqlQuery("select 1");
        wire(current);
        when(datasetSource.forRun(any(), eq(ACTOR))).thenReturn(Optional.of(mock(DbSource.class)));
        IllegalStateException failure = new IllegalStateException("pool exhausted");
        when(datasetRunner.run(anyString(), any(), anyString(), eq(ACTOR))).thenThrow(failure);

        assertThatThrownBy(() -> service().preview(request(), ACTOR, false))
                .isInstanceOf(BusinessException.class)
                .hasCause(failure);
    }

    // incident (#2944): 검사 실행 뒤 draft 에 싣다 실패하면 따로 흘린 행 칸이 버려지지 않아, 결과 전체만 한 행이 정리가
    // 거둘 때까지 저장소에 남았다.
    @Test
    void failureAfterExecution_discardsTheStoredRows() {
        DatasetInfo current = new DatasetInfo();
        current.setSqlQuery("select 1");
        wire(current);
        when(datasetSource.forRun(any(), eq(ACTOR))).thenReturn(Optional.of(mock(DbSource.class)));
        FederationQueryExecutor executor = mock(FederationQueryExecutor.class);
        List<ColumnHeader> columns = List.of(new ColumnHeader("n", ColumnType.INTEGER));
        when(executor.executeShapedStreaming(anyString(), any(), any(), anyString(), eq(ACTOR), anyInt(), any()))
                .thenAnswer(ReportRunnerStubs.streams(new FederationQueryExecutor.ShapedExecution(
                        new SqlResult(columns, List.of(new Object[]{1}, new Object[]{2})), false, Set.of())));
        when(dataStorageService.inlineRowLimit()).thenReturn(1);
        when(dataStorageService.openRows()).thenReturn("spool-1");
        List<String> discarded = new ArrayList<>();
        doAnswer(inv -> discarded.add(inv.getArgument(0))).when(dataStorageService).discardRows(anyString());
        doThrow(new IllegalStateException("draft write failed"))
                .when(dataStorageService).saveDatasetsByDraft(anyString(), eq(ACTOR), any());

        ReportSqlEditService service = new ReportSqlEditService(crudService, reportService, dataStorageService,
                workflowTracker, mock(ReportDocumentRecorder.class), savedSqlBindingService, datasetSource,
                new ReportDatasetRunner(executor, dataStorageService), new ObjectMapper(),
                mock(FormatFieldResolver.class));

        assertThatThrownBy(() -> service.preview(request(), ACTOR, false))
                .hasMessage("draft write failed");
        assertThat(discarded).containsExactly("spool-1");
    }

    private void wire(DatasetInfo current) {
        Report report = mock(Report.class);
        when(report.getUserId()).thenReturn(OWNER);
        when(report.getUniverseId()).thenReturn(7L);
        when(crudService.requireWritable(any(), eq(ReportActor.owner(ACTOR)))).thenReturn(report);
        ReportActor ownerSeat = ReportActor.ownerOf(report);
        ReportDetailResponse detail = mock(ReportDetailResponse.class);
        when(crudService.getDetail(any(), eq(ownerSeat))).thenReturn(detail);
        when(reportService.resolveDatasetInfo(detail, 0)).thenReturn(current);
        when(workflowTracker.runSync(anyString(), anyString(), anyString(), anyString(), any()))
                .thenAnswer(inv -> inv.<Function<String, Object>>getArgument(4).apply("node"));
    }

    private SqlEditPreviewRequest request() {
        SqlEditPreviewRequest request = new SqlEditPreviewRequest();
        request.setReportId(1L);
        request.setDatasetIndex(0);
        request.setSql(NEW_SQL);
        return request;
    }

    private ReportSqlEditService service() {
        return new ReportSqlEditService(crudService, reportService, dataStorageService, workflowTracker,
                mock(ReportDocumentRecorder.class), savedSqlBindingService, datasetSource,
                datasetRunner, new ObjectMapper(), mock(FormatFieldResolver.class));
    }
}
