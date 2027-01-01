package com.daquv.quvi.service.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import com.daquv.quvi.controller.IssueController;
import com.daquv.quvi.controller.PipelineController;
import com.daquv.quvi.service.approval.ApprovalCapabilityService;
import com.daquv.quvi.service.approval.ApprovalRequestService;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.issue.IssueService;
import com.daquv.quvi.service.inquirypurpose.InquiryPurposeService;
import com.daquv.quvi.service.dbbrowse.DbBrowseService;
import com.daquv.quvi.service.federation.federationsql.StatementSourcePlanner;
import com.daquv.quvi.service.nl2sql.Nl2sqlRowsFileService;
import com.daquv.quvi.service.listfolder.ListFolderScopes;
import com.daquv.quvi.service.listfolder.ListFolderService;
import com.daquv.quvi.service.report.DashboardService;
import com.daquv.quvi.service.report.RefreshPolicyStore;
import com.daquv.quvi.service.report.ReportCrudService;
import com.daquv.quvi.service.report.ReportExportImportService;
import com.daquv.quvi.service.report.ReportFolderService;
import com.daquv.quvi.service.report.ReportPptxWriter;
import com.daquv.quvi.service.report.ReportStandaloneHtml;
import com.daquv.quvi.service.savedsql.SavedSqlService;
import com.daquv.quvi.service.sl.SemanticAccessRuleService;
import com.daquv.quvi.service.universe.UniverseShareGate;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.SqlSourceRouter;
import com.daquv.quvi.service.sl.SqlTableResolver;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — with the MCP server on, the screen tool service holds every cataloged screen tool and offers all but the one that calls an LLM, knows which
 * of them write, and the file address the export tools hand out has its reader.
 *
 * Rule: MSF-SC1
 */
class McpScreenToolsStandWithTheMcpServerTest {

    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withBean(ToolPolicyService.class, () -> mock(ToolPolicyService.class))
            .withBean(AuditLogService.class, () -> mock(AuditLogService.class))
            .withBean(DbBrowseService.class, () -> mock(DbBrowseService.class))
            .withBean(SettingService.class, () -> mock(SettingService.class))
            .withBean(SlVersionService.class, () -> mock(SlVersionService.class))
            .withBean(SqlSourceRouter.class, () -> mock(SqlSourceRouter.class))
            .withBean(SqlTableResolver.class, () -> mock(SqlTableResolver.class))
            .withBean(SemanticService.class, () -> mock(SemanticService.class))
            .withBean(SavedSqlService.class, () -> mock(SavedSqlService.class))
            .withBean(ListFolderService.class, () -> mock(ListFolderService.class))
            .withBean(ListFolderScopes.class, () -> mock(ListFolderScopes.class))
            .withBean(UniverseShareGate.class, () -> mock(UniverseShareGate.class))
            .withBean(SemanticAccessRuleService.class, () -> mock(SemanticAccessRuleService.class))
            .withBean(ApprovalRequestService.class, () -> mock(ApprovalRequestService.class))
            .withBean(ApprovalCapabilityService.class, () -> mock(ApprovalCapabilityService.class))
            .withBean(ObjectMapper.class, ObjectMapper::new)
            .withBean(StatementSourcePlanner.class, () -> mock(StatementSourcePlanner.class))
            .withBean(Nl2sqlRowsFileService.class, () -> mock(Nl2sqlRowsFileService.class))
            .withBean(McpStatelessHandles.class, () -> mock(McpStatelessHandles.class))
            .withBean(InquiryPurposeService.class, () -> mock(InquiryPurposeService.class))
            .withBean(ReportCrudService.class, () -> mock(ReportCrudService.class))
            .withBean(ReportExportImportService.class, () -> mock(ReportExportImportService.class))
            .withBean(ReportFolderService.class, () -> mock(ReportFolderService.class))
            .withBean(DashboardService.class, () -> mock(DashboardService.class))
            .withBean(RefreshPolicyStore.class, () -> mock(RefreshPolicyStore.class))
            .withBean(ReportPptxWriter.class, () -> mock(ReportPptxWriter.class))
            .withBean(ReportStandaloneHtml.class, () -> mock(ReportStandaloneHtml.class))
            .withBean(IssueController.class, () -> mock(IssueController.class))
            .withBean(IssueService.class, () -> mock(IssueService.class))
            .withBean(PipelineController.class, () -> mock(PipelineController.class))
            .withUserConfiguration(McpScreenToolService.class, McpShapedSqlTool.class, McpShapedColumnsTool.class,
                    McpTablePreviewTool.class, McpScreenTables.class, McpSavedSqlTools.ListTool.class,
                    McpSavedSqlTools.RunTool.class,
                    McpSavedSqlTools.SaveTool.class, McpSavedSqlTools.UpdateTool.class, McpSavedSqlTools.ShareTool.class,
                    McpSavedSqlTools.UnshareTool.class, McpSavedSqlTools.DeleteTool.class,
                    McpSavedSqlFolderTools.CreateTool.class, McpSavedSqlFolderTools.RenameTool.class,
                    McpSavedSqlFolderTools.DeleteTool.class, McpSavedSqlFolderTools.MoveTool.class,
                    McpMyRecordTools.ListVocsTool.class, McpMyRecordTools.GetVocTool.class,
                    McpMyRecordTools.ListReleaseRequestsTool.class, McpMyRecordTools.GetReleaseRequestTool.class,
                    McpMyRecordTools.ListDecidableTool.class, McpMyRecordTools.MarkVocSeenTool.class,
                    McpMyRecordTools.ReplyVocTool.class, McpMyRecordTools.WithdrawVocTool.class,
                    McpExportTools.QueryTool.class, McpExportTools.AnswerItemTool.class,
                    McpExportFiles.class,
                    McpReportTools.ListTool.class, McpReportTools.ReadTool.class, McpReportTools.DeleteTool.class,
                    McpReportFileTools.ExportTool.class, McpReportFileTools.PlanTool.class,
                    McpReportFileTools.FormatsTool.class, McpReportFileTools.ExportHtmlTool.class,
                    McpInquiryPurposeTools.GetTool.class, McpInquiryPurposeTools.ListUndeclaredTool.class,
                    McpInquiryPurposeTools.ChooseTool.class, McpInquiryPurposeTools.DeclareTool.class,
                    McpReleaseRequestTools.ForResultTool.class, McpReleaseRequestTools.RequestTool.class,
                    McpReleaseRequestTools.CancelTool.class, McpReleaseRequestTools.ApproveTool.class,
                    McpReleaseRequestTools.RejectTool.class, McpReleaseRequestTools.RevokeTool.class,
                    McpNotificationResponseTools.ReadTool.class, McpNotificationResponseTools.ReportTool.class,
                    McpQuestionTools.ListTool.class, McpQuestionTools.GetTool.class, McpQuestionTools.BranchesTool.class,
                    McpQuestionTools.AssigneesTool.class, McpQuestionTools.AnswerTool.class,
                    McpQuestionTools.ForwardTool.class, McpQuestionTools.CloseTool.class,
                    McpPipelinePreviewTool.class);

    @Test
    void theServiceHoldsEveryScreenTool() {
        context.withPropertyValues(McpServer.PROPERTY_ENABLED + "=true")
                .run(c -> {
                    McpScreenToolService service = c.getBean(McpScreenToolService.class);
                    assertThat(service.offers(McpShapedSqlTool.NAME)).isTrue();
                    assertThat(service.offers(McpTablePreviewTool.NAME)).isTrue();
                    assertThat(c).hasSingleBean(McpExportFiles.class);
                    for (String name : McpScreenToolCatalog.names()) {
                        assertThat(service.offers(name)).as(name).isTrue();
                        assertThat(service.writes(name)).as(name).isEqualTo(McpScreenToolCatalog.writes().contains(name));
                    }
                });
    }
}
