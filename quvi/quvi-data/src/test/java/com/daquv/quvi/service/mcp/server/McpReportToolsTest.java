package com.daquv.quvi.service.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.dto.report.ReportAccessView;
import com.daquv.quvi.dto.report.ReportFolderDto;
import com.daquv.quvi.dto.report.ReportFolderView;
import com.daquv.quvi.dto.report.ReportSummaryResponse;
import com.daquv.quvi.entity.DashboardConfig;
import com.daquv.quvi.entity.ReportAutoRefresh;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.ReportAutoRefreshRepository;
import com.daquv.quvi.i18n.UiLanguage;
import com.daquv.quvi.service.report.DashboardService;
import com.daquv.quvi.service.report.RefreshPolicyStore;
import com.daquv.quvi.service.report.ReportActor;
import com.daquv.quvi.service.report.ReportCrudService;
import com.daquv.quvi.service.report.ReportExportImportService;
import com.daquv.quvi.service.report.ReportFolderService;
import com.daquv.quvi.service.report.ReportVersionService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — the report tools read in the owner's seat only: the list is the person's own reports (not those
 * shared to them) with their own folder and dashboard mark, the definition is the report's export with the share scope,
 * folder, auto refresh schedule and saved-definition heads beside it, a report the person does not own is refused as one
 * that does not exist, and the definition stands for every owner whether or not the deployment lets people export reports.
 * The auto refresh schedule is absent when it is off or stopped itself, carries the cron as stored, and otherwise the
 * interval in effect — never below the deployment's floor — and the tables it watches, by name.
 * Deleting one asks the person first, in the owner's seat only, and keeps the Data Endpoints the report embeds only when
 * the caller says so.
 *
 * Rule: MSF-SC15, MSF-SC20
 */
class McpReportToolsTest {

    private static final String USER = "user1";
    private static final LocalDateTime AT = LocalDateTime.of(2026, 12, 16, 9, 0);

    private final ReportCrudService reports = mock(ReportCrudService.class);
    private final ReportExportImportService exports = mock(ReportExportImportService.class);
    private final ReportFolderService folders = mock(ReportFolderService.class);
    private final DashboardService dashboards = mock(DashboardService.class);
    private final ReportAutoRefreshRepository refreshRows = mock(ReportAutoRefreshRepository.class);
    // The real store, so the deployment's floor (60 seconds here) is applied by its own rule.
    private final RefreshPolicyStore refreshPolicies = new RefreshPolicyStore(refreshRows, 60, 1, 3000, "");

    private static ReportSummaryResponse row(long id, String title, boolean mine, String scope) {
        ReportAccessView access = new ReportAccessView(scope != null, scope, mine, mine, mine ? null : "other",
                mine ? null : "Kim", false);
        return ReportSummaryResponse.builder().reportId(id).title(title).createdAt(AT).access(access).build();
    }

    private ReportFolderView folderView() {
        ReportFolderView view = new ReportFolderView();
        view.getFolders().add(new ReportFolderDto("f1", "Monthly"));
        view.getAssign().put("1", "f1");
        return view;
    }

    private McpReportTools.ListTool listTool() {
        return new McpReportTools.ListTool(reports, folders, dashboards);
    }

    private McpReportTools.ReadTool readTool() {
        return readTool(refreshPolicies);
    }

    private McpReportTools.ReadTool readTool(RefreshPolicyStore policies) {
        return new McpReportTools.ReadTool(reports, exports, folders, dashboards, policies,
                new ObjectMapper().findAndRegisterModules());
    }

    @Test
    void theListIsTheCallersOwnReportsWithTheirFolderAndDashboardMark() {
        when(reports.list(any(ReportActor.class))).thenReturn(List.of(
                row(1, "Sales", true, "UNIVERSE"), row(2, "Shared to me", false, "UNIVERSE"), row(3, "Draft", true, null)));
        when(folders.viewOf(USER)).thenReturn(folderView());
        when(dashboards.getDashboard(USER)).thenReturn(java.util.Optional.of(
                DashboardConfig.builder().userId(USER).universeId(7L).reportId(3L).build()));

        JsonNode data = listTool().call(USER, Map.of());

        assertThat(data.path("items")).extracting(i -> i.path("title").asText()).containsExactly("Sales", "Draft");
        JsonNode sales = data.path("items").get(0);
        assertThat(sales.path("shareScope").asText()).isEqualTo("UNIVERSE");
        assertThat(sales.path("folder").path("name").asText()).isEqualTo("Monthly");
        assertThat(sales.path("dashboard").asBoolean()).isFalse();
        JsonNode draft = data.path("items").get(1);
        assertThat(draft.path("shareScope").isNull()).isTrue();
        assertThat(draft.path("folder").isNull()).isTrue();
        assertThat(draft.path("dashboard").asBoolean()).isTrue();
    }

    @Test
    void theDefinitionIsTheExportWithShareFolderDashboardAndVersionHeads() {
        Map<String, Object> bundle = Map.of("bundleVersion", 1, "report", Map.of("title", "Sales"), "bookmarks", List.of());
        when(exports.exportForOwner(1L, USER)).thenReturn(
                new ReportExportImportService.OwnerExport(bundle, Map.of("$BOOKMARK_0", 41L)));
        when(reports.list(any(ReportActor.class))).thenReturn(List.of(row(1, "Sales", true, "USERS")));
        when(reports.shareTargets(eq(1L), any(ReportActor.class))).thenReturn(List.of("user2"));
        when(folders.viewOf(USER)).thenReturn(folderView());
        when(dashboards.getDashboard(USER)).thenReturn(java.util.Optional.of(
                DashboardConfig.builder().userId(USER).universeId(7L).reportId(1L).build()));
        when(reports.versions(eq(1L), any(ReportActor.class))).thenReturn(List.of(
                new ReportVersionService.VersionHead(9L, AT, ReportVersionService.Trigger.SAVE, true, "Sales")));

        JsonNode data = readTool().call(USER, Map.of("id", 1));

        assertThat(data.path("bundle").path("report").path("title").asText()).isEqualTo("Sales");
        assertThat(data.path("savedSqlIds").path("$BOOKMARK_0").asLong()).isEqualTo(41L);
        assertThat(data.path("shareScope").asText()).isEqualTo("USERS");
        assertThat(data.path("shareUserIds")).extracting(JsonNode::asText).containsExactly("user2");
        assertThat(data.path("folder").path("id").asText()).isEqualTo("f1");
        assertThat(data.path("dashboard").asBoolean()).isTrue();
        assertThat(data.path("versions").get(0).path("id").asLong()).isEqualTo(9L);
        assertThat(data.has("version")).isFalse();
    }

    @Test
    void aVersionIsReadOnlyWhenAskedFor() {
        when(exports.exportForOwner(1L, USER)).thenReturn(
                new ReportExportImportService.OwnerExport(Map.of("bundleVersion", 1), Map.of()));
        when(reports.list(any(ReportActor.class))).thenReturn(List.of(row(1, "Sales", true, null)));
        when(folders.viewOf(USER)).thenReturn(new ReportFolderView());
        when(dashboards.getDashboard(USER)).thenReturn(java.util.Optional.empty());
        when(reports.version(eq(1L), eq(9L), any(ReportActor.class))).thenReturn(
                new ReportVersionService.Definition("<html></html>", "[]", "q", "select 1", "[]", null));

        JsonNode data = readTool().call(USER, Map.of("id", 1, "versionId", 9));

        assertThat(data.path("version").path("templateSource").asText()).isEqualTo("<html></html>");
        assertThat(data.path("shareScope").isNull()).isTrue();
        assertThat(data.path("dashboard").asBoolean()).isFalse();
    }

    @Test
    void aReportOfSomeoneElseIsRefusedAsOneThatDoesNotExist() {
        when(exports.exportForOwner(anyLong(), eq(USER)))
                .thenThrow(new BusinessException(ExceptionMessage.NOT_FOUND));

        assertThatThrownBy(() -> readTool().call(USER, Map.of("id", 5)))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getMessage()).isEqualTo(new BusinessException(ExceptionMessage.NOT_FOUND).getMessage()));
    }

    private JsonNode autoRefreshOf(ReportAutoRefresh row) {
        return autoRefreshOf(row, refreshPolicies);
    }

    private JsonNode autoRefreshOf(ReportAutoRefresh row, RefreshPolicyStore policies) {
        when(exports.exportForOwner(1L, USER)).thenReturn(
                new ReportExportImportService.OwnerExport(Map.of("bundleVersion", 1), Map.of()));
        when(reports.list(any(ReportActor.class))).thenReturn(List.of(row(1, "Sales", true, null)));
        when(folders.viewOf(USER)).thenReturn(new ReportFolderView());
        when(dashboards.getDashboard(USER)).thenReturn(java.util.Optional.empty());
        when(refreshRows.findByReportId(1L)).thenReturn(java.util.Optional.ofNullable(row));
        return readTool(policies).call(USER, Map.of("id", 1)).get("autoRefresh");
    }

    @Test
    void autoRefreshIsNullWhenOffOrStoppedItself() {
        assertThat(autoRefreshOf(null).isNull()).isTrue();
        assertThat(autoRefreshOf(ReportAutoRefresh.builder().reportId(1L).enabled(false).intervalSec(600).build())
                .isNull()).isTrue();
        assertThat(autoRefreshOf(ReportAutoRefresh.builder().reportId(1L).enabled(true).intervalSec(600)
                .suspendedReason("failed 5 times in a row").build()).isNull()).isTrue();
    }

    @Test
    void autoRefreshCarriesTheCronAsStoredAndNoInterval() {
        JsonNode auto = autoRefreshOf(ReportAutoRefresh.builder().reportId(1L).enabled(true).intervalSec(600)
                .cron("0 10 6 * * *").build());

        assertThat(auto.path("cron").asText()).isEqualTo("0 10 6 * * *");
        assertThat(auto.path("intervalSec").isNull()).isTrue();
        assertThat(auto.path("watched").isArray()).isTrue();
        assertThat(auto.path("watched")).isEmpty();
    }

    @Test
    void autoRefreshWithoutCronCarriesTheIntervalInEffectAndTheWatchedTables() {
        JsonNode chosen = autoRefreshOf(ReportAutoRefresh.builder().reportId(1L).enabled(true).intervalSec(900)
                .probes("[{\"table\":\"sales\",\"expression\":\"MAX(updated_at)\"}]").build());
        assertThat(chosen.path("cron").isNull()).isTrue();
        assertThat(chosen.path("intervalSec").asInt()).isEqualTo(900);
        assertThat(chosen.path("watched").size()).isEqualTo(1);
        assertThat(chosen.path("watched").get(0).asText()).isEqualTo("sales");

        // Below the floor, or none chosen, the floor is what runs.
        assertThat(autoRefreshOf(ReportAutoRefresh.builder().reportId(1L).enabled(true).intervalSec(10).build())
                .path("intervalSec").asInt()).isEqualTo(60);
        assertThat(autoRefreshOf(ReportAutoRefresh.builder().reportId(1L).enabled(true).build())
                .path("intervalSec").asInt()).isEqualTo(60);
    }

    @Test
    void theIdMustBeAPositiveInteger() {
        assertThatThrownBy(() -> readTool().call(USER, Map.of("id", 0)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("'id' is required");
        assertThatThrownBy(() -> readTool().call(USER, Map.of("id", 1.5)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("'id' is required");
    }

    @Test
    void theDefinitionStandsForEveryOwnerWhateverTheExportSetting() {
        // Moving one's own report to an app must not depend on whether the deployment lets people export reports.
        assertThat(readTool().openTo(USER)).isTrue();
        assertThat(listTool().openTo(USER)).isTrue();
    }

    @Test
    void deletingAsksFirstInTheOwnersSeatAndKeepsTheEmbeddedEndpointsOnlyWhenAsked() {
        McpReportTools.DeleteTool delete = new McpReportTools.DeleteTool(reports);
        when(reports.list(any(ReportActor.class))).thenReturn(List.of(row(1, "Sales", true, null),
                row(2, "Shared to me", false, "UNIVERSE")));
        McpPersonDecision.Words en = new McpPersonDecision.Words(UiLanguage.EN);

        assertThat(delete.writes()).isTrue();
        assertThat(delete.question(USER, Map.of("id", 1, "keepDataEndpoints", true), en).message())
                .contains("'Sales'", "cannot be undone", "Data Endpoints it embeds are kept");
        assertThat(delete.question(USER, Map.of("id", 1), en).message()).contains("only it embeds are deleted with it");
        assertThatThrownBy(() -> delete.question(USER, Map.of("id", 2), en)).isInstanceOf(BusinessException.class);

        JsonNode done = delete.call(USER, Map.of("id", 1, "keepDataEndpoints", true));

        verify(reports).delete(eq(1L), any(ReportActor.class), eq(true));
        assertThat(done.path("deleted").asLong()).isEqualTo(1L);
        assertThatThrownBy(() -> delete.call(USER, Map.of("id", 2))).isInstanceOf(BusinessException.class);
        verify(reports, never()).delete(eq(2L), any(ReportActor.class), eq(false));
    }
}
