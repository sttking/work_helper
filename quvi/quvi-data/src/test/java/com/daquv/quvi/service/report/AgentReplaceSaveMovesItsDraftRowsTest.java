package com.daquv.quvi.service.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.report.DatasetInfo;
import com.daquv.quvi.dto.report.ReportSaveRequest;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.canvas.CanvasRenderer;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.report.ReportCrudService.SaveOrigin;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService;
import com.daquv.quvi.service.user.UserRoleService;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — 에이전트가 자기 Trigger 의 앞 보고서를 바꾸는 저장은 처음 저장처럼 초안의 행을 보고서 칸으로 옮기고 초안을 지운다.
 * 정식 스냅샷은 바꾼 목록만으로 통째로 다시 쓰여, 앞 보고서의 행이 같은 번호의 새 데이터셋 아래 남지 않는다. 초안의 행을 옮길 수 없으면
 * 새 데이터셋을 다시 돌린다.
 *
 * Rule: CR-I11, CR-I29
 */
class AgentReplaceSaveMovesItsDraftRowsTest {

    private static final String USER = "u1";
    private static final Long REPORT_ID = 44L;
    private static final String DRAFT = "draft-0a1b2c3d";

    private final ReportDataStorageService store = mock(ReportDataStorageService.class);
    private final FederationQueryExecutor federation = mock(FederationQueryExecutor.class);
    private final ReportCrudService crud = mock(ReportCrudService.class);
    private final ReportWorkflowTracker tracker = mock(ReportWorkflowTracker.class);
    private final ReportSavedSqlCoordinator savedSql = mock(ReportSavedSqlCoordinator.class);
    private ReportService service;

    @BeforeEach
    void setUp() {
        // 앞 실행이 남긴 정식 스냅샷 — 세 칸 모두 행이 있다.
        when(store.presentDatasetIndices(REPORT_ID)).thenReturn(Set.of(0, 1, 2));
        when(store.getAllDatasets(REPORT_ID)).thenReturn(List.of(slot("previous"), slot("previous"), slot("previous")));
        when(store.readDraftOwner(DRAFT)).thenReturn(USER);
        when(store.draftWrittenAt(DRAFT)).thenReturn(Instant.parse("2026-12-01T00:00:00Z"));

        DbSourceService dbSources = mock(DbSourceService.class);
        when(dbSources.defaultDbSourceForTurn(USER)).thenReturn(Optional.of(mock(DbSource.class)));
        SqlResult rerun = new SqlResult(List.of(new ColumnHeader("c", ColumnType.VARCHAR)),
                List.<Object[]>of(new Object[]{"rerun"}));
        when(federation.executeShapedStreaming(any(), any(), any(), any(), any(), anyInt(), any()))
                .thenAnswer(ReportRunnerStubs.streams(new FederationQueryExecutor.ShapedExecution(rerun, false, Set.of())));

        when(tracker.runAsync(any(), any(), any(), any(), any())).thenAnswer(inv -> {
            Function<String, CompletableFuture<Map<String, Object>>> work = inv.getArgument(4);
            return work.apply("node-test");
        });
        when(savedSql.coordinateForUpdate(anyList(), any(), any()))
                .thenReturn(CompletableFuture.completedFuture(new ReportSavedSqlCoordinator.Trail()));
        Report owned = mock(Report.class);
        when(owned.getUserId()).thenReturn(USER);
        when(owned.getUniverseId()).thenReturn(7L);
        when(crud.requireWritable(REPORT_ID, ReportActor.owner(USER))).thenReturn(owned);
        Report updated = mock(Report.class);
        when(updated.getReportId()).thenReturn(REPORT_ID);
        when(updated.getTitle()).thenReturn("매출");
        when(crud.update(eq(REPORT_ID), any(), eq(new ReportActor(USER, false, 7L)), eq(SaveOrigin.OWNER)))
                .thenReturn(updated);

        service = new ReportService(
                mock(SavedSqlBindingService.class), crud, store,
                new CanvasRenderer(), new ObjectMapper(), tracker, savedSql,
                ReportDatasetSourceStubs.defaultingTo(dbSources),
                mock(RefreshPolicyStore.class),
                ReportRunnerStubs.runnerOver(federation, store),
                mock(ReportDocumentRecorder.class),
                new ReportDatasetMasker(mock(UserRoleService.class)),
                mock(ReportAttachmentRows.class));
    }

    @Test
    void theDraftRowsReplaceTheWholeSnapshot_andTheDraftIsDiscarded() {
        when(store.getAllDatasetsByDraft(DRAFT)).thenReturn(List.of(slot("drafted"), slot("drafted")));

        List<DatasetInfo> stored = replace();

        assertThat(stored).as("새 목록의 두 칸뿐 — 앞 보고서의 셋째 칸은 남지 않는다").hasSize(2)
                .allSatisfy(ds -> assertThat(firstCell(ds)).isEqualTo("drafted"));
        verify(store).deleteByDraft(DRAFT);
    }

    @Test
    void aDraftWhoseRowsCannotBeMovedIsRunAgain_neverLeftWithThePreviousRows() {
        when(store.getAllDatasetsByDraft(DRAFT)).thenReturn(List.of());

        List<DatasetInfo> stored = replace();

        assertThat(stored).hasSize(2).allSatisfy(ds -> assertThat(firstCell(ds)).isEqualTo("rerun"));
    }

    @SuppressWarnings("unchecked")
    private List<DatasetInfo> replace() {
        ReportSaveRequest request = new ReportSaveRequest();
        request.setTitle("매출");
        request.setDraftId(DRAFT);
        request.setDatasetsJson("[{\"sqlQuery\":\"SELECT month_sales\",\"userQuestion\":\"월별 매출\"},"
                + "{\"sqlQuery\":\"SELECT region_sales\",\"userQuestion\":\"지역별 매출\"}]");

        service.replaceWithBookmark(REPORT_ID, request, USER).join();

        ArgumentCaptor<List<DatasetInfo>> stored = ArgumentCaptor.forClass(List.class);
        verify(store).saveDatasets(eq(REPORT_ID), stored.capture());
        return stored.getValue();
    }

    private static Object firstCell(DatasetInfo ds) {
        return ds.getRawData().rows().get(0)[0];
    }

    private static DatasetInfo slot(String value) {
        DatasetInfo ds = new DatasetInfo();
        ds.setRows(new SqlResult(List.of(new ColumnHeader("c", ColumnType.VARCHAR)),
                List.<Object[]>of(new Object[]{value})), null);
        return ds;
    }
}
