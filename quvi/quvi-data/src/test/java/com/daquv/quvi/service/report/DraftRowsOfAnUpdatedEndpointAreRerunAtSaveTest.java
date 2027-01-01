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
import com.daquv.quvi.service.savedsql.SavedSqlBindingService;
import com.daquv.quvi.service.user.UserRoleService;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: incident — 2026-12 (issue #9629) OpenInCanvas 초안 뒤에 UpdateDataEndpoint 로 그 endpoint 의 SQL 을 고치고 저장하면, 저장은
 * endpoint 의 새 SQL 을 복사하면서 행은 초안의 것(옛 SQL)을 옮겨, 다음 갱신까지 보고서의 숫자가 그 SQL 과 맞지 않았다.
 * 잠그는 주장: 초안이 돈 뒤에 고친 endpoint 의 데이터셋은 저장할 때 지금 SQL 로 다시 돌고, 다른 데이터셋은 초안의 행을 옮긴다.
 * Rule: CR-I32
 */
class DraftRowsOfAnUpdatedEndpointAreRerunAtSaveTest {

    private static final String USER = "u1";
    private static final String DRAFT = "draft-0a1b2c3d";
    private static final Instant DRAFT_RAN = Instant.parse("2026-12-01T00:00:00Z");

    private final ReportDataStorageService store = mock(ReportDataStorageService.class);
    private final FederationQueryExecutor federation = mock(FederationQueryExecutor.class);
    private final ReportCrudService crud = mock(ReportCrudService.class);
    private final ReportWorkflowTracker tracker = mock(ReportWorkflowTracker.class);
    private final ReportSavedSqlCoordinator savedSql = mock(ReportSavedSqlCoordinator.class);
    private ReportService service;

    @BeforeEach
    void setUp() {
        when(store.readDraftOwner(DRAFT)).thenReturn(USER);
        when(store.draftWrittenAt(DRAFT)).thenReturn(DRAFT_RAN);
        when(store.getAllDatasetsByDraft(DRAFT)).thenReturn(List.of(draftSlot(), draftSlot()));

        DbSourceService dbSources = mock(DbSourceService.class);
        when(dbSources.defaultDbSourceForTurn(USER)).thenReturn(Optional.of(mock(DbSource.class)));
        SqlResult fresh = new SqlResult(List.of(new ColumnHeader("c", ColumnType.VARCHAR)),
                List.<Object[]>of(new Object[]{"new"}, new Object[]{"new"}));
        when(federation.executeShapedStreaming(eq("SELECT edited"), any(), any(), any(), any(), anyInt(), any()))
                .thenAnswer(ReportRunnerStubs.streams(new FederationQueryExecutor.ShapedExecution(fresh, false, Set.of())));

        when(tracker.runAsync(any(), any(), any(), any(), any())).thenAnswer(inv -> {
            Function<String, CompletableFuture<Map<String, Object>>> work = inv.getArgument(4);
            return work.apply("node-test");
        });
        // 저장이 Saved SQL 을 만들며 하는 대로: endpoint 에서 온 데이터셋은 endpoint 의 지금 SQL 을 받고 출처를 비운다.
        when(savedSql.coordinateForSave(anyList(), any())).thenAnswer(inv -> {
            List<DatasetInfo> datasets = inv.getArgument(0);
            for (DatasetInfo ds : datasets) {
                if (ds.getEndpointId() != null) ds.setSqlQuery("SELECT edited");
                ds.setEndpointId(null);
            }
            return CompletableFuture.completedFuture(new ReportSavedSqlCoordinator.Trail());
        });
        Report saved = mock(Report.class);
        when(saved.getReportId()).thenReturn(7L);
        when(saved.getTitle()).thenReturn("매출");
        when(crud.save(any(), any())).thenReturn(saved);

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
    void anEndpointUpdatedAfterTheDraftRanIsRunAgain_theOtherDatasetKeepsTheDraftRows() {
        when(savedSql.endpointUpdatedAt("ep-1", USER)).thenReturn(Optional.of(DRAFT_RAN.plusSeconds(60)));

        List<DatasetInfo> stored = save();

        assertThat(stored.get(0).getRawData().rowCount()).as("지금 SQL 로 다시 돈 행").isEqualTo(2);
        assertThat(stored.get(1).getRawData().rowCount()).as("초안의 행").isEqualTo(1);
    }

    @Test
    void anEndpointLastUpdatedBeforeTheDraftRanKeepsTheDraftRows() {
        when(savedSql.endpointUpdatedAt("ep-1", USER)).thenReturn(Optional.of(DRAFT_RAN.minusSeconds(60)));

        List<DatasetInfo> stored = save();

        assertThat(stored).allSatisfy(ds -> assertThat(ds.getRawData().rowCount()).isEqualTo(1));
    }

    @SuppressWarnings("unchecked")
    private List<DatasetInfo> save() {
        ReportSaveRequest request = new ReportSaveRequest();
        request.setTitle("매출");
        request.setDraftId(DRAFT);
        request.setDatasetsJson("[{\"sqlQuery\":\"SELECT drafted\",\"userQuestion\":\"월별 매출\",\"endpointId\":\"ep-1\"},"
                + "{\"sqlQuery\":\"SELECT plain\",\"userQuestion\":\"지역별 매출\"}]");

        service.saveWithBookmark(request, USER).join();

        ArgumentCaptor<List<DatasetInfo>> stored = ArgumentCaptor.forClass(List.class);
        verify(store).saveDatasets(eq(7L), stored.capture());
        return stored.getValue();
    }

    private static DatasetInfo draftSlot() {
        DatasetInfo ds = new DatasetInfo();
        ds.setRows(new SqlResult(List.of(new ColumnHeader("c", ColumnType.VARCHAR)),
                List.<Object[]>of(new Object[]{"old"})), null);
        return ds;
    }
}
