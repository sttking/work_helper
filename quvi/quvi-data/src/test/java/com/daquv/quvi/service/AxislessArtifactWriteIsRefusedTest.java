package com.daquv.quvi.service;

import com.daquv.quvi.service.dbbrowse.DbBrowseService;
import com.daquv.quvi.service.sl.VersionSettingService;
import com.daquv.quvi.service.universe.UniverseConfigService;
import com.daquv.quvi.service.universe.UniverseService;

import com.daquv.quvi.dto.savedsql.SavedSqlSaveRequest;
import com.daquv.quvi.dto.savedsql.SavedSqlBindingSaveRequest;
import com.daquv.quvi.dto.report.ReportSaveRequest;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.DataEndpointShareTargetRepository;
import com.daquv.quvi.repository.DataEndpointToolNameRepository;
import com.daquv.quvi.repository.ReportAutoRefreshRepository;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.repository.DashboardConfigRepository;
import com.daquv.quvi.repository.SavedSqlRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.signal.SignalEventRecorder;
import com.daquv.quvi.service.savedsql.FormatFieldResolver;
import com.daquv.quvi.service.savedsql.SavedSqlService;
import com.daquv.quvi.service.savedsql.SelfStandingSqlGuard;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService;
import com.daquv.quvi.service.report.ReportCrudService;
import com.daquv.quvi.service.report.ReportDatasetSource;
import com.daquv.quvi.service.mcp.server.McpDataEndpointStore;
import com.daquv.quvi.service.report.ReportAccessPolicy;
import com.daquv.quvi.service.report.ReportShareTargets;
import com.daquv.quvi.service.report.ReportDocumentRecorder;
import com.daquv.quvi.service.report.ReportVersionService;
import com.daquv.quvi.service.report.ReportDataStorageService;
import com.daquv.quvi.service.report.ReportAttachmentRows;
import com.daquv.quvi.service.report.ReportExportImportService;
import com.daquv.quvi.service.report.DashboardService;
import com.daquv.quvi.service.sl.SemanticAccessRuleService;
import com.daquv.quvi.service.universe.UniverseShareGate;
import com.daquv.quvi.service.user.UserNameService;
import com.daquv.quvi.service.federation.federationsql.StatementSourcePlanner;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — <b>범위 없이는 사용자 저장물이 태어나지 않는다.</b>
 *
 * <p>축 없이 저장된 행은 저장만 되고 쓸 수가 없다: 실행 좌표가 유도되지 않아 돌릴 수 없고, 그
 * 사용자가 범위를 고르는 순간 목록 조회가 concrete id 로만 훑어 영영 안 보이며, 그때는 지우는
 * 경로도 그 행을 못 잡는다. 되살릴 방법이 없으므로 저장 성공을 돌려주면 안 된다.
 *
 * <p>다섯 입구를 각각 잡는 이유: 규칙은 입구마다 한 줄이라 한 곳만 예전 해소로 돌아가도 그 표면
 * 하나가 조용히 죽은 행을 다시 만들기 시작한다. 저장소를 건드리지 않았다는 것까지 본다 —
 * 던지기 <b>전에</b> 쓰면 거절이 아니다.
 */
class AxislessArtifactWriteIsRefusedTest {

    private static final String USER = "nobody";

    private SettingService settingService;
    private SavedSqlRepository bookmarkRepository;
    private ReportRepository reportRepository;
    private DashboardConfigRepository dashboardRepository;

    @BeforeEach
    void setUp() {
        UserRepository users = mock(UserRepository.class);
        when(users.findLive(USER)).thenReturn(Optional.empty());
        settingService = new SettingService(users, mock(UniverseConfigService.class),
                mock(VersionSettingService.class));
        // 배포 기본 범위가 없는 배포 — 이 사용자에게는 어떤 좌표도 없다.
        ReflectionTestUtils.setField(settingService, "defaultUniverseId", null);

        bookmarkRepository = mock(SavedSqlRepository.class);
        reportRepository = mock(ReportRepository.class);
        dashboardRepository = mock(DashboardConfigRepository.class);
    }

    @Test
    void bookmarkSave_isRefused() {
        SavedSqlBindingService service = new SavedSqlBindingService(
                bookmarkRepository, mock(FormatFieldResolver.class),
                mock(TextStoreService.class),
                settingService, mock(UniverseService.class),
                mock(SignalEventRecorder.class), mock(SelfStandingSqlGuard.class), mock(WorkflowRepository.class),
                reportRepository, mock(DbBrowseService.class), mock(StatementSourcePlanner.class),
                mock(DataEndpointToolNameRepository.class), mock(DataEndpointShareTargetRepository.class));

        SavedSqlBindingSaveRequest request = new SavedSqlBindingSaveRequest();
        request.setSqlTemplate("SELECT 1");
        request.setOriginalSql("SELECT 1");

        assertThatThrownBy(() -> service.save(request, USER))
                .isInstanceOf(BusinessException.class);
        verifyNoInteractions(bookmarkRepository);
    }

    @Test
    void savedSqlSave_isRefused() {
        SavedSqlSaveRequest request = new SavedSqlSaveRequest();
        request.setTitle("t");
        request.setSql("SELECT 1");
        SavedSqlService service = new SavedSqlService(
                bookmarkRepository, mock(UserNameService.class), mock(TextStoreService.class),
                settingService, mock(UniverseShareGate.class), mock(DbSourceService.class),
                mock(SignalEventRecorder.class), mock(WorkflowRepository.class),
                mock(SelfStandingSqlGuard.class), mock(SavedSqlBindingService.class),
                mock(DbBrowseService.class), mock(StatementSourcePlanner.class));

        assertThatThrownBy(() -> service.save(request, USER))
                .isInstanceOf(BusinessException.class);
        verifyNoInteractions(bookmarkRepository);
    }

    @Test
    void reportSave_isRefused() {
        ReportCrudService service = new ReportCrudService(
                reportRepository, dashboardRepository, mock(ReportAutoRefreshRepository.class), mock(TextStoreService.class),
                mock(ReportDataStorageService.class), new ObjectMapper(),
                mock(SavedSqlBindingService.class), settingService, mock(UserRepository.class), mock(UserNameService.class),
                mock(SemanticAccessRuleService.class), mock(UniverseShareGate.class),
                mock(WorkflowRepository.class),
                new ReportAccessPolicy(reportRepository, settingService, mock(ReportShareTargets.class)),
                mock(ReportDocumentRecorder.class), mock(ReportVersionService.class),
                mock(ReportShareTargets.class), mock(ObjectProvider.class), mock(McpDataEndpointStore.class));

        assertThatThrownBy(() -> service.save(new ReportSaveRequest(), USER))
                .isInstanceOf(BusinessException.class);
        verifyNoInteractions(reportRepository);
    }

    @Test
    void dashboardPin_isRefused() {
        DashboardService service = new DashboardService(
                dashboardRepository, settingService,
                new ReportAccessPolicy(reportRepository, settingService, mock(ReportShareTargets.class)));

        assertThatThrownBy(() -> service.setDashboard(USER, null))
                .isInstanceOf(BusinessException.class);
        verifyNoInteractions(dashboardRepository);
    }

    @Test
    void reportImport_isRefused() {
        ReportExportImportService service = new ReportExportImportService(
                reportRepository, bookmarkRepository, dashboardRepository,
                mock(TextStoreService.class), new ObjectMapper(), settingService,
                mock(UniverseService.class), mock(ReportCrudService.class), mock(ReportDatasetSource.class),
                mock(SelfStandingSqlGuard.class), new SavedSqlBindingService(
                        bookmarkRepository, mock(FormatFieldResolver.class), mock(TextStoreService.class),
                        settingService, mock(UniverseService.class), mock(SignalEventRecorder.class),
                        mock(SelfStandingSqlGuard.class), mock(WorkflowRepository.class), reportRepository,
                        mock(DbBrowseService.class), mock(StatementSourcePlanner.class),
                        mock(DataEndpointToolNameRepository.class), mock(DataEndpointShareTargetRepository.class)),
                mock(ReportAttachmentRows.class));

        assertThatThrownBy(() -> service.importReport(Map.of("bundleVersion", 1), USER, false))
                .isInstanceOf(BusinessException.class);
        verifyNoInteractions(reportRepository, bookmarkRepository, dashboardRepository);
    }
}
