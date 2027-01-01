package com.daquv.quvi.service.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.HashMap;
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
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.RefusedBeforeExecutionException;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.canvas.CanvasRenderer;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService;
import com.daquv.quvi.service.user.UserRoleService;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: incident — 2026-12-01 OpenInCanvas 초안을 만들 때 실패·거절된 Data Endpoint 가 0행 dataset 으로 초안 칸에 앉고 저장이
 * 그 칸을 그대로 옮겨, 화면은 사유 없이 빈 차트를 그리고 저장한 보고서는 갱신 전까지 0행에 머물렀다(run issue #8591).
 * 잠그는 주장: 읽지 못한 dataset 은 초안 칸을 비우고 그 사유를 답과 화면에 싣는다. 저장은 그 칸을 다시 돌리고, 다시 실패하면
 * 0행 칸으로 굳히지 않는다.
 */
class ReportDraftUnreadDatasetTest {

    private static final String USER = "u1";
    private static final String REFUSAL = "이 표를 읽을 권한이 없습니다";

    private final Map<String, String> owners = new HashMap<>();
    private final Map<String, String> views = new HashMap<>();
    private final ReportDataStorageService store = mock(ReportDataStorageService.class);
    private final FederationQueryExecutor federation = mock(FederationQueryExecutor.class);
    private final ReportCrudService crud = mock(ReportCrudService.class);
    private final ReportWorkflowTracker tracker = mock(ReportWorkflowTracker.class);
    private final ReportSavedSqlCoordinator savedSql = mock(ReportSavedSqlCoordinator.class);
    private ReportService service;

    @BeforeEach
    void setUp() {
        doAnswer(inv -> {
            owners.put(inv.getArgument(0), inv.getArgument(1));
            views.put(inv.getArgument(0), inv.getArgument(2));
            return null;
        }).when(store).saveDraftView(anyString(), anyString(), anyString());
        when(store.readDraftOwner(anyString())).thenAnswer(inv -> owners.get(inv.<String>getArgument(0)));
        when(store.readDraftView(anyString())).thenAnswer(inv -> views.get(inv.<String>getArgument(0)));

        DbSourceService dbSources = mock(DbSourceService.class);
        when(dbSources.defaultDbSourceForTurn(USER)).thenReturn(Optional.of(mock(DbSource.class)));
        SqlResult rows = new SqlResult(List.of(new ColumnHeader("c", ColumnType.VARCHAR)),
                List.<Object[]>of(new Object[]{"x"}));
        when(federation.executeShapedStreaming(eq("SELECT ok"), any(), any(), any(), any(), anyInt(), any()))
                .thenAnswer(ReportRunnerStubs.streams(new FederationQueryExecutor.ShapedExecution(rows, false, Set.of())));
        when(federation.executeShapedStreaming(eq("SELECT refused"), any(), any(), any(), any(), anyInt(), any()))
                .thenThrow(new RefusedBeforeExecutionException(ExceptionMessage.NOT_AUTHORIZED, REFUSAL));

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
    @SuppressWarnings("unchecked")
    void aRefusedEndpointLeavesItsDraftSlotEmptyAndTheAnswerAndScreenSayWhy() {
        Map<String, Object> part = service.draftOf("<html><body>매출</body></html>", "매출", USER, List.of(
                new ReportService.DraftDataset("SELECT ok", "월별 매출", "ep-1"),
                new ReportService.DraftDataset("SELECT refused", "지역별 매출", "ep-2")), 0);

        ArgumentCaptor<List<DatasetInfo>> slots = ArgumentCaptor.forClass(List.class);
        verify(store).saveDatasetsByDraft(anyString(), eq(USER), slots.capture());
        assertThat(slots.getValue()).hasSize(2);
        assertThat(slots.getValue().get(0).getRawData().rowCount()).isEqualTo(1);
        assertThat(slots.getValue().get(1)).as("0행 칸이 있으면 저장이 그것을 옮긴다").isNull();

        assertThat((List<Map<String, Object>>) part.get("failed_datasets")).singleElement().satisfies(f -> {
            assertThat(f).containsEntry("dataset_index", 1).containsEntry("endpoint_id", "ep-2")
                    .containsEntry("refusal", REFUSAL);
        });
        Map<String, Object> view = service.draftView((String) part.get("view_draft_id"), USER);
        assertThat((List<String>) view.get("notices")).singleElement().asString()
                .contains("지역별 매출").contains(REFUSAL);
    }

    @Test
    @SuppressWarnings("unchecked")
    void savingRerunsTheEmptySlotAndDoesNotFreezeAFailureAsZeroRows() {
        String draftId = "draft-1a2b3c4d";
        owners.put(draftId, USER);
        DatasetInfo adopted = new DatasetInfo();
        adopted.setSqlQuery("SELECT ok");
        adopted.setRows(new SqlResult(List.of(new ColumnHeader("c", ColumnType.VARCHAR)),
                List.<Object[]>of(new Object[]{"x"})), null);
        List<DatasetInfo> draftSlots = new ArrayList<>();
        draftSlots.add(adopted);
        draftSlots.add(null);
        when(store.getAllDatasetsByDraft(draftId)).thenReturn(draftSlots);
        when(tracker.runAsync(any(), any(), any(), any(), any())).thenAnswer(inv -> {
            Function<String, CompletableFuture<Map<String, Object>>> work = inv.getArgument(4);
            return work.apply("node-test");
        });
        when(savedSql.coordinateForSave(anyList(), any()))
                .thenReturn(CompletableFuture.completedFuture(new ReportSavedSqlCoordinator.Trail()));
        Report saved = mock(Report.class);
        when(saved.getReportId()).thenReturn(7L);
        when(saved.getTitle()).thenReturn("매출");
        when(crud.save(any(), any())).thenReturn(saved);

        ReportSaveRequest request = new ReportSaveRequest();
        request.setTitle("매출");
        request.setDraftId(draftId);
        request.setDatasetsJson("[{\"sqlQuery\":\"SELECT ok\",\"userQuestion\":\"월별 매출\"},"
                + "{\"sqlQuery\":\"SELECT refused\",\"userQuestion\":\"지역별 매출\"}]");

        service.saveWithBookmark(request, USER).join();

        ArgumentCaptor<List<DatasetInfo>> stored = ArgumentCaptor.forClass(List.class);
        verify(store).saveDatasets(eq(7L), stored.capture());
        assertThat(stored.getValue()).hasSize(2);
        assertThat(stored.getValue().get(0).getRawData().rowCount()).isEqualTo(1);
        assertThat(stored.getValue().get(1)).as("비워 두면 갱신이 다시 시도하고 그 사유를 보인다").isNull();
    }
}
