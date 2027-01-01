package com.daquv.quvi.service.report;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import com.daquv.quvi.dto.report.ReportSaveRequest;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService;
import com.daquv.quvi.service.canvas.CanvasRenderer;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.user.UserRoleService;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — 요청 본문이 든 편집 draft id 는 그 draft 의 저장된 소유자가 저장하는 사람일 때만 쓰고 지운다.
 * 남의 draft id 로는 그 행이 내 보고서에 옮겨 오지 않고, 그 사람의 draft 도 지워지지 않는다. draft id 는 8자리 hex 라
 * 맞힐 수 있다. 대리 저장(소유자가 아닌 사람이 고침)에서 draft 의 소유자는 보고서 소유자가 아니라 저장하는 사람이다.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ReportDraftOwnershipTest {

    private static final Long REPORT_ID = 11L;
    private static final String CHIPS = "[{\"label\":\"기존\",\"sqlQuery\":\"SELECT a FROM t\"}]";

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

    private ReportService service;

    @BeforeEach
    void setUp() {
        service = new ReportService(
                savedSqlBindingService, crudService, dataStorageService,
                templateRenderer, new ObjectMapper(), workflowTracker, savedSqlCoordinator,
                ReportDatasetSourceStubs.defaultingTo(dbConnectionService),
                refreshPolicyStore, ReportRunnerStubs.runnerOver(federationQueryExecutor, dataStorageService),
                documentRecorder,
                new ReportDatasetMasker(mock(UserRoleService.class)),
                mock(ReportAttachmentRows.class));
        when(workflowTracker.runAsync(any(), any(), any(), any(), any())).thenAnswer(inv -> {
            Function<String, CompletableFuture<Map<String, Object>>> work = inv.getArgument(4);
            return work.apply("node-test");
        });
        when(savedSqlCoordinator.coordinateForUpdate(anyList(), any(), any()))
                .thenReturn(CompletableFuture.completedFuture(new ReportSavedSqlCoordinator.Trail()));
        Report updated = mock(Report.class);
        when(updated.getReportId()).thenReturn(REPORT_ID);
        when(updated.getTitle()).thenReturn("매출 보고서");
        when(crudService.update(eq(REPORT_ID), any(), any(), any())).thenReturn(updated);
        when(dataStorageService.presentDatasetIndices(REPORT_ID)).thenReturn(Set.of(0));
    }

    private void ownerIs(String ownerId) {
        Report owned = mock(Report.class);
        when(owned.getUserId()).thenReturn(ownerId);
        when(crudService.requireWritable(eq(REPORT_ID), any())).thenReturn(owned);
    }

    private static ReportSaveRequest request(String editDraftIdsJson) {
        ReportSaveRequest request = new ReportSaveRequest();
        request.setTitle("매출 보고서");
        request.setDatasetsJson(CHIPS);
        request.setEditDraftIdsJson(editDraftIdsJson);
        return request;
    }

    @Test
    @DisplayName("남의 편집 draft id 를 실어 저장해도 그 draft 는 지워지지 않는다")
    void aForeignEditDraftIsNeitherAdoptedNorDeleted() {
        ownerIs("u1");
        when(dataStorageService.readDraftOwner("draft-edit-x")).thenReturn("u2");

        service.updateWithBookmark(REPORT_ID, request("{\"0\":\"draft-edit-x\"}"), "u1").join();

        verify(dataStorageService, never()).deleteByDraft("draft-edit-x");
    }

    @Test
    @DisplayName("자기 편집 draft 는 저장 뒤 지워진다")
    void anOwnEditDraftIsCleanedUp() {
        ownerIs("u1");
        when(dataStorageService.readDraftOwner("draft-edit-x")).thenReturn("u1");

        service.updateWithBookmark(REPORT_ID, request("{\"0\":\"draft-edit-x\"}"), "u1").join();

        verify(dataStorageService).deleteByDraft("draft-edit-x");
    }

    @Test
    @DisplayName("대리 저장은 보고서 소유자의 draft 가 아니라 저장하는 사람의 draft 만 지운다")
    void aDelegatedSaveDiscardsOnlyTheActorsDrafts() {
        ownerIs("u1");
        when(dataStorageService.readDraftOwner("draft-edit-mine")).thenReturn("admin");
        when(dataStorageService.readDraftOwner("draft-edit-owners")).thenReturn("u1");

        service.updateWithBookmark(REPORT_ID,
                request("{\"0\":\"draft-edit-mine\",\"1\":\"draft-edit-owners\"}"), "admin", true).join();

        verify(dataStorageService).deleteByDraft("draft-edit-mine");
        verify(dataStorageService, never()).deleteByDraft("draft-edit-owners");
    }
}
