package com.daquv.quvi.service.report;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.report.ReportDatasetPageDto;
import com.daquv.quvi.dto.report.DatasetInfo;
import com.daquv.quvi.dto.report.ReportAccessView;
import com.daquv.quvi.dto.report.ReportDetailResponse;
import com.daquv.quvi.dto.report.ReportRefreshPolicy;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.MaskFormat;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.canvas.CanvasRenderer;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService;
import com.daquv.quvi.service.user.UserRoleService;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 보고서 스냅샷은 원본으로 저장되고, 실행한 자리가 굳힌 컬럼 판정이 스냅샷과 함께 저장소를
 * 왕복해 나가는 자리에서 걸린다: 운영자에게는 모든 사람에게 가리는 컬럼만, 일반 사용자에게는 일반 사용자에게만 가리는
 * 컬럼까지.
 *
 * Rule: DM-A8, DM-O10, DM-O11
 */
class ReportSnapshotMaskingTest extends BaseIntegrationTest {

    private static final String NAME = "홍길동";
    private static final String SSN = "9001011234567";

    @Autowired
    private ReportDataStorageService storage;

    @Autowired
    private TextStoreService textStore;

    private static DatasetInfo dataset() {
        DatasetInfo ds = new DatasetInfo();
        ds.setLabel("customers");
        ds.setRows(new SqlResult(
                List.of(new ColumnHeader("dept", ColumnType.VARCHAR),
                        new ColumnHeader("name", ColumnType.VARCHAR),
                        new ColumnHeader("ssn", ColumnType.VARCHAR)),
                new ArrayList<>(List.<Object[]>of(new Object[]{"영업", NAME, SSN}))), null);
        ds.setOperatorMask(Map.of(2, MaskFormat.FULL));
        ds.setUserMask(Map.of(1, MaskFormat.FULL, 2, MaskFormat.FULL));
        return ds;
    }

    private static ReportDatasetMasker masker() {
        UserRoleService roles = mock(UserRoleService.class);
        when(roles.rolesOfUserId("op")).thenReturn(Set.of(QuviRole.UNIVERSE_ADMIN));
        when(roles.rolesOfUserId("cu")).thenReturn(Set.of());
        return new ReportDatasetMasker(roles);
    }

    @Test
    void thePlanSurvivesStorageAndMasksEachViewerDifferently_whileTheSnapshotStaysOriginal() {
        long reportId = 990_001L;
        storage.saveDatasets(reportId, List.of(dataset()));
        ReportDatasetMasker masker = masker();

        ReportDatasetPageDto forOperator =
                masker.forViewer(storage.getDatasetPage(reportId, 0, 0, 10), masker.isOperator("op"));
        ReportDatasetPageDto forUser =
                masker.forViewer(storage.getDatasetPage(reportId, 0, 0, 10), masker.isOperator("cu"));
        ReportDatasetPageDto forUnknown =
                masker.forViewer(storage.getDatasetPage(reportId, 0, 0, 10), masker.isOperator("nobody"));

        assertThat(forOperator.getRows().get(0)).containsExactly("영업", NAME, "***");
        assertThat(forUser.getRows().get(0)).containsExactly("영업", "***", "***");
        assertThat(forUnknown.getRows().get(0)).as("역할을 모르면 더 가려진 쪽이 나간다")
                .containsExactly("영업", "***", "***");
        assertThat(storage.getAllDatasets(reportId).get(0).getRawData().rows().get(0))
                .as("스냅샷은 원본이다 — refresh 의 보존 분기와 refine 이 이것을 되읽는다")
                .containsExactly("영업", NAME, SSN);
    }

    /**
     * 2026-11-05 incident(#2778): 초안에서 저장한 보고서가 판정 없이 원본을 내보냈다 — 행을 넘겨받는 자리가
     * 판정은 두고 왔다. 저장 요청에서 파싱한 dataset 은 판정을 싣지 않으므로, 판정은 행과 함께 와야 한다.
     */
    @Test
    void aReportSavedFromADraftKeepsTheDraftRunsVerdict() {
        String draftId = "draft-2778";
        long reportId = 990_002L;
        storage.saveDatasetsByDraft(draftId, "cu", List.of(dataset()));

        DatasetInfo fromRequest = new DatasetInfo();
        fromRequest.setLabel("customers");
        fromRequest.adoptRows(storage.getAllDatasetsByDraft(draftId).get(0));
        storage.saveDatasets(reportId, List.of(fromRequest));

        ReportDatasetMasker masker = masker();
        ReportDatasetPageDto forUser =
                masker.forViewer(storage.getDatasetPage(reportId, 0, 0, 10), masker.isOperator("cu"));
        assertThat(forUser.getRows().get(0)).containsExactly("영업", "***", "***");
    }

    /** 고지는 그 열람자에게 실제로 가려지는 것이 있을 때만 선다 — 없는데 뜨는 각주는 아무 뜻이 없다. */
    @Test
    void theNoticeFollowsWhatThisViewerActuallyLoses() {
        DatasetInfo usersOnly = dataset();
        usersOnly.setOperatorMask(Map.of());

        assertThat(masker().masksAnything(List.of(usersOnly), true)).isFalse();
        assertThat(masker().masksAnything(List.of(usersOnly), false)).isTrue();
    }

    /** 답이 연 저장 전 초안도 저장된 보고서와 같은 판정으로 고지한다 — 가려지는 컬럼이 있는 사람에게만, 이유 없이 *** 로 보이지 않게. */
    @Test
    void aDraftOpenedByAnAnswerSaysWhenItMasksForThisViewer() {
        DatasetInfo usersOnly = dataset();
        usersOnly.setOperatorMask(Map.of());
        String draftId = "draft-dm-o11";
        storage.saveDatasetsByDraft(draftId, "cu", List.of(usersOnly));
        storage.saveDraftView(draftId, "cu", "{\"html_css\":\"<p>x</p>\"}");
        String operatorDraftId = "draft-dm-o11-op";
        storage.saveDatasetsByDraft(operatorDraftId, "op", List.of(usersOnly));
        storage.saveDraftView(operatorDraftId, "op", "{\"html_css\":\"<p>x</p>\"}");
        ObjectMapper mapper = new ObjectMapper();
        ReportService service = new ReportService(
                mock(SavedSqlBindingService.class), mock(ReportCrudService.class), storage,
                new CanvasRenderer(), mapper, mock(ReportWorkflowTracker.class),
                mock(ReportSavedSqlCoordinator.class),
                ReportDatasetSourceStubs.defaultingTo(mock(DbSourceService.class)),
                mock(RefreshPolicyStore.class),
                ReportRunnerStubs.runnerOver(mock(FederationQueryExecutor.class), mock(ReportDataStorageService.class)),
                mock(ReportDocumentRecorder.class), masker(), mock(ReportAttachmentRows.class));

        assertThat(service.draftView(draftId, "cu")).containsKey("notices");
        assertThat(service.draftView(operatorDraftId, "op")).doesNotContainKey("notices");
        assertThat(service.maskedColumnsNotices(List.of(usersOnly), "cu")).hasSize(1);
        assertThat(service.maskedColumnsNotices(List.of(usersOnly), "op")).isEmpty();
    }

    /** 파일 하나로 나가는 보고서도 화면과 같은 고지를 싣는다 — 받은 사람이 *** 컬럼을 까닭 없이 보지 않게. */
    @Test
    void theSingleFileMaterialsCarryTheMaskingNoticeForThisViewer() {
        DatasetInfo usersOnly = dataset();
        usersOnly.setOperatorMask(Map.of());
        long reportId = 990_004L;
        storage.saveDatasets(reportId, List.of(usersOnly));
        ReportCrudService crud = mock(ReportCrudService.class);
        when(crud.getDetail(eq(reportId), any())).thenAnswer(inv -> ReportDetailResponse.builder()
                .reportId(reportId).title("customers").templateSource("{\"index.html\":\"<html/>\"}")
                .access(new ReportAccessView(false, null, true, true, null, null, false)).build());
        RefreshPolicyStore policies = mock(RefreshPolicyStore.class);
        when(policies.readReportPolicy(reportId)).thenReturn(new ReportRefreshPolicy());
        ReportService service = new ReportService(
                mock(SavedSqlBindingService.class), crud, storage,
                new CanvasRenderer(), new ObjectMapper(), mock(ReportWorkflowTracker.class),
                mock(ReportSavedSqlCoordinator.class),
                ReportDatasetSourceStubs.defaultingTo(mock(DbSourceService.class)),
                policies,
                ReportRunnerStubs.runnerOver(mock(FederationQueryExecutor.class), mock(ReportDataStorageService.class)),
                mock(ReportDocumentRecorder.class), masker(), mock(ReportAttachmentRows.class));

        assertThat(service.exportParts(reportId, "cu", false).notices())
                .isEqualTo(service.getDetailRendered(reportId, "cu").getNotices())
                .hasSize(1);
        assertThat(service.exportParts(reportId, "op", false).notices()).isEmpty();
    }

    /**
     * 판정이 적혀 있었으나 읽지 못하면 "가릴 것 없음" 이 아니다 — 행은 원본으로 저장돼 있으므로 모든 열람자에게
     * 모든 컬럼을 가린다.
     */
    @ParameterizedTest
    @ValueSource(strings = {
            "{not json",
            "{\"label\":\"customers\",\"rowCount\":1,\"maskOperators\":{\"x\":\"FULL\"}}",
            "{\"label\":\"customers\",\"rowCount\":1,\"maskUsers\":\"FULL\"}"})
    void aStoredVerdictThatCannotBeReadMasksEveryColumnForEveryViewer(String meta) {
        long reportId = 990_003L;
        storage.saveDatasets(reportId, List.of(dataset()));
        textStore.write(TextStoreEntityType.CUSTOM_REPORT_DATA, String.valueOf(reportId), "ds:0:meta", meta);
        ReportDatasetMasker masker = masker();

        ReportDatasetPageDto forOperator =
                masker.forViewer(storage.getDatasetPage(reportId, 0, 0, 10), masker.isOperator("op"));
        ReportDatasetPageDto forUser =
                masker.forViewer(storage.getDatasetPage(reportId, 0, 0, 10), masker.isOperator("cu"));
        assertThat(forOperator.getRows().get(0)).containsExactly("***", "***", "***");
        assertThat(forUser.getRows().get(0)).containsExactly("***", "***", "***");

        List<DatasetInfo> datasets = storage.getAllDatasets(reportId);
        assertThat(masker.forViewer(datasets, true).get(0).getRawData().rows().get(0))
                .containsExactly("***", "***", "***");
        assertThat(masker.masksAnything(datasets, true)).isTrue();
    }
}
