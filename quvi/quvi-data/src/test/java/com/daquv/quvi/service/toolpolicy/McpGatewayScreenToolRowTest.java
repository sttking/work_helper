package com.daquv.quvi.service.toolpolicy;

import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.McpUserGrantRepository;
import com.daquv.quvi.repository.RemoteMcpServerRepository;
import com.daquv.quvi.repository.ToolMainRepository;
import com.daquv.quvi.service.agent.MainWiring;
import com.daquv.quvi.service.mcp.McpToolRegistry;
import com.daquv.quvi.service.mcp.server.McpExportTools;
import com.daquv.quvi.service.mcp.server.McpMyRecordTools;
import com.daquv.quvi.service.mcp.server.McpNotificationResponseTools;
import com.daquv.quvi.service.mcp.server.McpPipelinePreviewTool;
import com.daquv.quvi.service.mcp.server.McpQuestionTools;
import com.daquv.quvi.service.mcp.server.McpInquiryPurposeTools;
import com.daquv.quvi.service.mcp.server.McpReleaseRequestTools;
import com.daquv.quvi.service.mcp.server.McpReportFileTools;
import com.daquv.quvi.service.mcp.server.McpReportTools;
import com.daquv.quvi.service.mcp.server.McpSavedSqlFolderTools;
import com.daquv.quvi.service.mcp.server.McpSavedSqlTools;
import com.daquv.quvi.service.mcp.server.McpScreenToolCatalog;
import com.daquv.quvi.service.mcp.server.McpShapedColumnsTool;
import com.daquv.quvi.service.mcp.server.McpShapedSqlTool;
import com.daquv.quvi.service.mcp.server.McpSurface;
import com.daquv.quvi.service.mcp.server.McpTablePreviewTool;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — where the MCP server is on, MCP Gateway has a row for each of them on the data
 * surface the operator can hide or open, a read for one that reads and a write for one that writes; without it,
 * there is no such row.
 *
 * Rule: MSF-SC1
 */
class McpGatewayScreenToolRowTest {

    private static final List<String> SCREEN_TOOLS = List.of(McpShapedSqlTool.NAME, McpShapedColumnsTool.NAME,
            McpTablePreviewTool.NAME, McpSavedSqlTools.LIST, McpSavedSqlTools.RUN,
            McpMyRecordTools.LIST_VOCS, McpMyRecordTools.GET_VOC, McpMyRecordTools.MARK_VOC_SEEN,
            McpMyRecordTools.LIST_RELEASE_REQUESTS, McpMyRecordTools.GET_RELEASE_REQUEST, McpMyRecordTools.LIST_DECIDABLE, McpExportTools.QUERY,
            McpExportTools.ANSWER_ITEM, McpInquiryPurposeTools.GET, McpInquiryPurposeTools.LIST_UNDECLARED,
            McpReleaseRequestTools.FOR_RESULT, McpReportTools.LIST, McpReportTools.READ,
            McpReportFileTools.EXPORT_PPTX, McpReportFileTools.PLAN_PPTX, McpReportFileTools.EXPORT_HTML,
            McpReportFileTools.READ_FORMATS,
            McpQuestionTools.LIST, McpQuestionTools.GET, McpQuestionTools.BRANCHES, McpQuestionTools.ASSIGNEES,
            McpPipelinePreviewTool.NAME);
    private static final List<String> WRITING_SCREEN_TOOLS = List.of(McpSavedSqlTools.SAVE, McpSavedSqlTools.UPDATE,
            McpSavedSqlTools.SHARE, McpSavedSqlTools.UNSHARE, McpSavedSqlTools.DELETE, McpSavedSqlFolderTools.CREATE,
            McpSavedSqlFolderTools.RENAME, McpSavedSqlFolderTools.DELETE, McpSavedSqlFolderTools.MOVE,
            McpInquiryPurposeTools.CHOOSE, McpInquiryPurposeTools.DECLARE, McpReleaseRequestTools.REQUEST,
            McpReleaseRequestTools.CANCEL,
            McpReleaseRequestTools.APPROVE, McpReleaseRequestTools.REJECT, McpReleaseRequestTools.REVOKE,
            McpMyRecordTools.REPLY_VOC, McpMyRecordTools.WITHDRAW_VOC,
            McpNotificationResponseTools.REPORT, McpReportTools.DELETE,
            McpQuestionTools.ANSWER, McpQuestionTools.FORWARD, McpQuestionTools.CLOSE);

    private static String onDataSurface(String tool) {
        return McpSurface.DATA.getServerName() + ToolPolicyService.SURFACE_SEPARATOR + tool;
    }

    @Test
    void withTheMcpServer_eachScreenToolHasAReadRowOnTheDataSurface() {
        McpGatewayService gateway = gateway(true);

        for (String tool : SCREEN_TOOLS) {
            assertThat(gateway.toolPolicies().tools()).as(tool).filteredOn(t -> t.name().equals(onDataSurface(tool)))
                    .singleElement().satisfies(row -> {
                        assertThat(row.exposable()).isTrue();
                        assertThat(row.operation()).isFalse();
                        assertThat(row.inheritedFrom()).isEqualTo(tool);
                    });
        }
    }

    @Test
    void withTheMcpServer_eachWritingScreenToolHasAWriteRowOnTheDataSurface() {
        McpGatewayService gateway = gateway(true);

        assertThat(McpScreenToolCatalog.writes()).containsExactlyInAnyOrderElementsOf(WRITING_SCREEN_TOOLS);
        for (String tool : WRITING_SCREEN_TOOLS) {
            assertThat(gateway.toolPolicies().tools()).as(tool).filteredOn(t -> t.name().equals(onDataSurface(tool)))
                    .singleElement().satisfies(row -> {
                        assertThat(row.exposable()).isTrue();
                        assertThat(row.operation()).isTrue();
                        assertThat(row.inheritedFrom()).isEqualTo(tool);
                    });
        }
    }

    @Test
    void withoutTheMcpServer_thereIsNoRow() {
        for (String tool : McpScreenToolCatalog.names()) {
            assertThat(names(gateway(false))).doesNotContain(onDataSurface(tool));
        }
    }

    private static List<String> names(McpGatewayService gateway) {
        return gateway.toolPolicies().tools().stream().map(McpGatewayService.ToolRow::name).toList();
    }

    private static McpGatewayService gateway(boolean mcpServer) {
        ToolPolicyService policies = mock(ToolPolicyService.class);
        when(policies.read()).thenReturn(new ToolPolicyService.Document(false, Map.of()));
        MainWiring wiring = mock(MainWiring.class);
        when(wiring.carriedOnAnyMain()).thenReturn(name -> true);
        McpGatewayService gateway = new McpGatewayService(policies, mock(ToolMainRepository.class),
                mock(LayerVersionRepository.class), mock(McpToolRegistry.class), mock(RemoteMcpServerRepository.class),
                mock(McpUserGrantRepository.class), wiring);
        ReflectionTestUtils.setField(gateway, "mcpServerEnabled", mcpServer);
        return gateway;
    }
}
