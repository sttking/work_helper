package com.daquv.quvi.controller;

import com.daquv.quvi.dto.report.DashboardConfigRequest;
import com.daquv.quvi.dto.report.ReportImportRequest;
import com.daquv.quvi.dto.report.ReportSaveRequest;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.report.DashboardService;
import com.daquv.quvi.service.report.ReportAutoRefreshSettingsService;
import com.daquv.quvi.service.report.ReportCrudService;
import com.daquv.quvi.service.report.ReportDataStorageService;
import com.daquv.quvi.service.report.ReportDatasetValues;
import com.daquv.quvi.service.report.ReportExportImportService;
import com.daquv.quvi.service.report.ReportFolderService;
import com.daquv.quvi.service.report.ReportPptxWriter;
import com.daquv.quvi.service.report.ReportService;
import com.daquv.quvi.service.report.ReportSqlEditService;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * Purpose: refactor-safety — 행위자가 없는 요청은 보고서·대시보드 handler 어디서든 NOT_AUTHENTICATED(401)로 끝난다.
 * 행위자를 {@code getCurrentUser().getUserId()} 로 꺼내던 handler 는 같은 요청이 NPE(500)가 됐다.
 */
class ReportActorNotAuthenticatedTest {

    private ReportController reportController;
    private DashboardController dashboardController;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
        reportController = new ReportController(
                mock(ReportCrudService.class), mock(ReportService.class), mock(ReportDatasetValues.class),
                mock(ReportExportImportService.class),
                mock(ReportDataStorageService.class), mock(ReportSqlEditService.class),
                mock(ReportAutoRefreshSettingsService.class), mock(ReportFolderService.class),
                mock(ReportPptxWriter.class));
        dashboardController = new DashboardController(mock(DashboardService.class));
    }

    @Test
    void reportWritesRejectMissingActorAsNotAuthenticated() {
        assertNotAuthenticated(() -> reportController.saveWithBookmark(new ReportSaveRequest()));
        assertNotAuthenticated(() -> reportController.update(1L, new ReportSaveRequest()));
        assertNotAuthenticated(() -> reportController.importReport(new ReportImportRequest()));
    }

    @Test
    void dashboardHandlersRejectMissingActorAsNotAuthenticated() {
        assertNotAuthenticated(() -> dashboardController.setDashboard(new DashboardConfigRequest()));
        assertNotAuthenticated(() -> dashboardController.getDashboard());
        assertNotAuthenticated(() -> dashboardController.removeDashboard());
    }

    private static void assertNotAuthenticated(ThrowingCallable call) {
        assertThatThrownBy(call)
                .isInstanceOf(BusinessException.class)
                .extracting("exceptionMessage")
                .isEqualTo(ExceptionMessage.NOT_AUTHENTICATED);
    }
}
