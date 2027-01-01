package com.daquv.quvi.service.report;

import com.daquv.quvi.service.report.ReportCrudService.SaveOrigin;
import com.daquv.quvi.service.canvas.CanvasRenderer;
import com.daquv.quvi.dto.report.ReportSaveRequest;
import com.daquv.quvi.dto.report.DatasetInfo;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.user.UserRoleService;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 기존 보고서에 "보고서에 추가" 한 chip 은 저장해도 정식 스냅샷에 행이 없어,
 *          "최신 데이터로 갱신" 을 한 번 더 눌러야 보고서 수정이 그 데이터를 그릴 수 있었다
 *          (2026-09-21: 추가 → 저장 → 수정, 또는 추가 → 수정 시 새 dataset 차트가 빈 채로 그려짐).
 *          잠그는 주장:
 *            (1) 저장은 추가 chip 의 편집 draft 행을 SQL 재실행 없이 정식 스냅샷의 새 슬롯으로 옮긴다.
 *            (2) 편집 draft 가 없으면 저장이 스냅샷에 없는 chip 만 실행해 채우고, 이미 행이 있는 chip 은
 *                다시 돌리지 않는다. 실행이 실패한 chip 은 0행으로 굳히지 않으며, 한 chip 의 실패가
 *                같은 저장의 다른 chip 을 막지 않는다.
 *            (3) 채울 슬롯이 없는 저장은 스냅샷 행을 읽지 않는다 — 판정에 필요한 건 idx 집합뿐이다.
 *          Purpose: property — 편집 draft 를 옮기는 저장은 옮기는 칸만 읽고 쓴다. 다른 chip 의 행은 읽지도 다시 쓰지도
 *          않는다 — chip 이 k 개면 SQL 하나를 고친 저장이 k 개 chip 의 행을 치르던 자리다.
 *          Purpose: invariant — 목록에서 지운 칸의 정식 스냅샷 행은 저장이 걷는다 — 그 칸을 쓰는 자리는 비어 그려진다.
 *
 * Rule: CR-C5
 */
@ExtendWith(MockitoExtension.class)
public class ReportAddedDatasetWithoutRefreshTest {

    @Mock private SavedSqlBindingService savedSqlBindingService;
    @Mock private ReportCrudService crudService;
    @Mock private ReportDataStorageService dataStorageService;
    @Mock private CanvasRenderer templateRenderer;
    @Mock private ReportWorkflowTracker workflowTracker;
    @Mock private ReportSavedSqlCoordinator savedSqlCoordinator;
    @Mock private DbSourceService dbConnectionService;
    @Mock private RefreshPolicyStore refreshPolicyStore;
    @Mock private FederationQueryExecutor federationQueryExecutor;
    @Mock private ReportDocumentRecorder documentRecorder;

    private static final Long REPORT_ID = 11L;
    private static final String TWO_CHIPS = "["
            + "{\"label\":\"기존\",\"sqlQuery\":\"SELECT a FROM t\"},"
            + "{\"label\":\"추가\",\"sqlQuery\":\"SELECT b FROM t\"}]";
    private static final String FOUR_CHIPS = "["
            + "{\"label\":\"기존\",\"sqlQuery\":\"SELECT a FROM t\"},"
            + "{\"label\":\"추가1\",\"sqlQuery\":\"SELECT b FROM t\"},"
            + "{\"label\":\"추가2\",\"sqlQuery\":\"SELECT c FROM t\"},"
            + "{\"label\":\"추가3\",\"sqlQuery\":\"SELECT d FROM t\"}]";

    private ReportService service;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        service = new ReportService(
                savedSqlBindingService, crudService, dataStorageService,
                templateRenderer, objectMapper, workflowTracker, savedSqlCoordinator,
                ReportDatasetSourceStubs.defaultingTo(dbConnectionService),
                refreshPolicyStore, ReportRunnerStubs.runnerOver(federationQueryExecutor, dataStorageService),
                documentRecorder,
                new ReportDatasetMasker(mock(UserRoleService.class)),
                mock(ReportAttachmentRows.class));

        // 저장은 게이트를 먼저 지난다 — 그 뒤의 소유 축은 게이트가 돌려준 소유자다.
        Report owned = mock(Report.class);
        when(owned.getUserId()).thenReturn("u1");
        when(owned.getUniverseId()).thenReturn(7L);
        when(crudService.requireWritable(REPORT_ID, ReportActor.owner("u1"))).thenReturn(owned);
    }

    private void stubUpdatePath() {
        when(workflowTracker.runAsync(any(), any(), any(), any(), any()))
                .thenAnswer(inv -> {
                    Function<String, CompletableFuture<Map<String, Object>>> work = inv.getArgument(4);
                    return work.apply("node-test");
                });
        when(savedSqlCoordinator.coordinateForUpdate(anyList(), any(), any()))
                .thenReturn(CompletableFuture.completedFuture(new ReportSavedSqlCoordinator.Trail()));
        Report updated = mock(Report.class);
        when(updated.getReportId()).thenReturn(REPORT_ID);
        when(updated.getTitle()).thenReturn("매출 보고서");
        when(crudService.update(eq(REPORT_ID), any(), eq(new ReportActor("u1", false, 7L)), eq(SaveOrigin.OWNER))).thenReturn(updated);
    }

    private void stubAddedChipExecutes(SqlResult result) {
        when(dbConnectionService.defaultDbSourceForTurn("u1"))
                .thenReturn(Optional.of(mock(DbSource.class)));
        when(federationQueryExecutor.executeShapedStreaming(eq("SELECT b FROM t"), any(), any(), anyString(), eq("u1"), anyInt(), any()))
                .thenAnswer(ReportRunnerStubs.streams(new FederationQueryExecutor.ShapedExecution(result, false, Set.of())));
    }

    private static SqlResult rows(String col, Object... values) {
        List<Object[]> rows = new ArrayList<>();
        for (Object v : values) rows.add(new Object[]{v});
        return new SqlResult(List.of(new ColumnHeader(col, ColumnType.VARCHAR)), rows);
    }

    private static DatasetInfo stored(String label, SqlResult data) {
        DatasetInfo ds = new DatasetInfo();
        ds.setLabel(label);
        ds.setRows(data, null);
        return ds;
    }

    private static List<DatasetInfo> snapshotOf(DatasetInfo... slots) {
        return new ArrayList<>(Arrays.asList(slots));
    }

    private static ReportSaveRequest saveRequest(String editDraftIdsJson) {
        ReportSaveRequest request = new ReportSaveRequest();
        request.setTitle("매출 보고서");
        request.setDatasetsJson(TWO_CHIPS);
        request.setEditDraftIdsJson(editDraftIdsJson);
        return request;
    }

    @Test
    @DisplayName("저장 — 추가 chip 의 편집 draft 행을 재실행 없이 정식 스냅샷 새 슬롯으로 옮긴다")
    void save_movesAddedChipDraftIntoSnapshot() {
        stubUpdatePath();
        SqlResult draftRows = rows("b", "d1", "d2", "d3");
        // 이관 전에는 기존 chip 만 있고, 이관이 슬롯을 채운 뒤라 누락 슬롯 채우기는 할 일이 없다.
        when(dataStorageService.presentDatasetIndices(REPORT_ID)).thenReturn(Set.of(0), Set.of(0, 1));
        when(dataStorageService.readDraftOwner("draft-edit-x")).thenReturn("u1");
        when(dataStorageService.getAllDatasetsByDraft("draft-edit-x"))
                .thenReturn(snapshotOf(null, stored("추가", draftRows)));

        service.updateWithBookmark(REPORT_ID, saveRequest("{\"1\":\"draft-edit-x\"}"), "u1").join();

        Map<Integer, DatasetInfo> saved = savedSlots();
        assertThat(saved).containsOnlyKeys(1);
        assertThat(saved.get(1).getRawData()).isSameAs(draftRows);
        assertThat(saved.get(1).getLabel()).isEqualTo("추가");
        verify(dataStorageService, never()).saveDatasets(any(), any());
        verify(dataStorageService, never()).getAllDatasets(any());
        verify(federationQueryExecutor, never()).executeShapedStreaming(any(), any(), any(), any(), any(), anyInt(), any());
    }

    @Test
    @DisplayName("저장 — 기존 chip 하나의 SQL 수정은 그 칸만 읽고 쓴다, 다른 chip 의 행은 읽지 않는다")
    void save_editedChipDraft_touchesOnlyThatSlot() {
        stubUpdatePath();
        SqlResult editedRows = rows("b", "e1", "e2");
        when(dataStorageService.presentDatasetIndices(REPORT_ID)).thenReturn(Set.of(0, 1));
        when(dataStorageService.getDataset(REPORT_ID, 1)).thenReturn(stored("추가", rows("b", "old")));
        when(dataStorageService.readDraftOwner("draft-edit-y")).thenReturn("u1");
        when(dataStorageService.getAllDatasetsByDraft("draft-edit-y"))
                .thenReturn(snapshotOf(null, stored("추가", editedRows)));

        service.updateWithBookmark(REPORT_ID, saveRequest("{\"1\":\"draft-edit-y\"}"), "u1").join();

        Map<Integer, DatasetInfo> saved = savedSlots();
        assertThat(saved).containsOnlyKeys(1);
        assertThat(saved.get(1).getRawData()).isSameAs(editedRows);
        verify(dataStorageService, never()).getDataset(REPORT_ID, 0);
        verify(dataStorageService, never()).getAllDatasets(any());
        verify(dataStorageService, never()).saveDatasets(any(), any());
    }

    private Map<Integer, DatasetInfo> savedSlots() {
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<Integer, DatasetInfo>> saved = ArgumentCaptor.forClass(Map.class);
        verify(dataStorageService).saveDatasetSlots(eq(REPORT_ID), saved.capture());
        return saved.getValue();
    }

    @Test
    @DisplayName("저장 — 편집 draft 가 없으면 추가 chip 만 실행해 채운다, 기존 chip 행은 그대로")
    void save_withoutDraft_executesOnlyAddedChip() {
        stubUpdatePath();
        SqlResult oldRows = rows("a", "old");
        when(dataStorageService.presentDatasetIndices(REPORT_ID)).thenReturn(Set.of(0));
        when(dataStorageService.getAllDatasets(REPORT_ID)).thenReturn(snapshotOf(stored("기존", oldRows)));
        stubAddedChipExecutes(rows("b", "new1", "new2"));

        service.updateWithBookmark(REPORT_ID, saveRequest(null), "u1").join();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<DatasetInfo>> saved = ArgumentCaptor.forClass(List.class);
        verify(dataStorageService).saveDatasets(eq(REPORT_ID), saved.capture());
        assertThat(saved.getValue()).hasSize(2);
        assertThat(saved.getValue().get(0).getRawData()).isSameAs(oldRows);
        assertThat(saved.getValue().get(1).getRawData().rowCount()).isEqualTo(2);
        verify(federationQueryExecutor, times(1)).executeShapedStreaming(any(), any(), any(), any(), any(), anyInt(), any());
    }

    @Test
    @DisplayName("저장 — 모든 chip 이 이미 스냅샷에 있으면 스냅샷을 건드리지 않는다")
    void save_noAddedChip_leavesSnapshotAlone() {
        stubUpdatePath();
        when(dataStorageService.presentDatasetIndices(REPORT_ID)).thenReturn(Set.of(0, 1));

        service.updateWithBookmark(REPORT_ID, saveRequest(null), "u1").join();

        verify(dataStorageService, never()).saveDatasets(any(), any());
        verify(federationQueryExecutor, never()).executeShapedStreaming(any(), any(), any(), any(), any(), anyInt(), any());
        // 채울 슬롯이 없는 저장은 행을 한 줄도 읽지 않는다 — 17k 행 보고서의 저장이 전량 역직렬화를 치르면 안 된다.
        verify(dataStorageService, never()).getAllDatasets(any());
    }

    @Test
    @DisplayName("저장 — 빈 슬롯 셋 중 하나만 실행에 성공하면 그 하나만 병합되고 나머지는 슬롯이 안 생긴다")
    void save_partialExecutionFailure_mergesOnlySucceededSlot() {
        stubUpdatePath();
        SqlResult oldRows = rows("a", "old");
        when(dataStorageService.presentDatasetIndices(REPORT_ID)).thenReturn(Set.of(0));
        when(dataStorageService.getAllDatasets(REPORT_ID)).thenReturn(snapshotOf(stored("기존", oldRows)));
        when(dbConnectionService.defaultDbSourceForTurn("u1"))
                .thenReturn(Optional.of(mock(DbSource.class)));
        // 추가1·추가3 은 실행이 던지고 추가2 만 행을 낸다 — 한 chip 의 실패가 뒤 chip 을 못 돌게 하면 안 된다.
        when(federationQueryExecutor.executeShapedStreaming(eq("SELECT b FROM t"), any(), any(), anyString(), eq("u1"), anyInt(), any()))
                .thenThrow(new RuntimeException("실행 실패"));
        when(federationQueryExecutor.executeShapedStreaming(eq("SELECT c FROM t"), any(), any(), anyString(), eq("u1"), anyInt(), any()))
                .thenAnswer(ReportRunnerStubs.streams(new FederationQueryExecutor.ShapedExecution(rows("c", "n1", "n2"), false, Set.of())));
        when(federationQueryExecutor.executeShapedStreaming(eq("SELECT d FROM t"), any(), any(), anyString(), eq("u1"), anyInt(), any()))
                .thenThrow(new RuntimeException("실행 실패"));

        ReportSaveRequest request = saveRequest(null);
        request.setDatasetsJson(FOUR_CHIPS);
        service.updateWithBookmark(REPORT_ID, request, "u1").join();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<DatasetInfo>> saved = ArgumentCaptor.forClass(List.class);
        verify(dataStorageService).saveDatasets(eq(REPORT_ID), saved.capture());
        // idx3 은 자리조차 만들지 않는다 — 실패한 꼬리가 빈 슬롯으로 굳으면 refresh 가 복구할 신호를 잃는다.
        assertThat(saved.getValue()).hasSize(3);
        assertThat(saved.getValue().get(0).getRawData()).isSameAs(oldRows);
        assertThat(saved.getValue().get(1)).isNull();
        assertThat(saved.getValue().get(2).getRawData().rowCount()).isEqualTo(2);
        verify(federationQueryExecutor, times(3)).executeShapedStreaming(any(), any(), any(), anyString(), eq("u1"), anyInt(), any());
    }

    @Test
    @DisplayName("저장 — 추가 chip 실행이 실패하면 0행 슬롯으로 굳히지 않는다")
    void save_failedExecution_isNotPersistedAsEmpty() {
        stubUpdatePath();
        when(dataStorageService.presentDatasetIndices(REPORT_ID)).thenReturn(Set.of(0));
        when(dbConnectionService.defaultDbSourceForTurn("u1")).thenReturn(Optional.empty());

        service.updateWithBookmark(REPORT_ID, saveRequest(null), "u1").join();

        verify(dataStorageService, never()).saveDatasets(any(), any());
        // 실행이 실패했으면 쓸 일이 없으니 전량 읽기도 없다.
        verify(dataStorageService, never()).getAllDatasets(any());
    }

    @Test
    @DisplayName("저장 — 목록에서 지운 칸의 스냅샷 행을 걷는다, 남은 칸은 그대로")
    void save_dropsTheRowsOfADeletedSlot() {
        stubUpdatePath();
        SqlResult keptRows = rows("a", "kept");
        when(dataStorageService.presentDatasetIndices(REPORT_ID)).thenReturn(Set.of(0, 1));
        when(dataStorageService.getAllDatasets(REPORT_ID))
                .thenReturn(snapshotOf(stored("기존", keptRows), stored("지운 칸", rows("b", "deleted"))));
        ReportSaveRequest request = saveRequest(null);
        request.setDatasetsJson("[{\"label\":\"기존\",\"sqlQuery\":\"SELECT a FROM t\"},null]");

        service.updateWithBookmark(REPORT_ID, request, "u1").join();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<DatasetInfo>> saved = ArgumentCaptor.forClass(List.class);
        verify(dataStorageService).saveDatasets(eq(REPORT_ID), saved.capture());
        assertThat(saved.getValue().get(0).getRawData()).isSameAs(keptRows);
        assertThat(saved.getValue().get(1)).isNull();
    }
}
