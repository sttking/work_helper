package com.daquv.quvi.service.mcp.server;

import java.util.List;
import java.util.stream.Stream;

/**
 * 화면 도구({@link McpScreenTool})의 이름 — MCP Gateway 의 줄과 조회·조작 판정({@link McpDataPlaneService#isRead})이 도구 bean
 * 없이 이름을 알아야 해서 여기 모은다. 새 화면 도구는 여기에도 이름을 더해야 운영자가 그 정책을 걸 수 있다 — 쓰는 도구는
 * {@link #writes} 에 둔다(Gateway 의 줄이 조작이 된다). 모델에게도 내는 것은 {@link #forModel} 에도 둔다.
 */
public final class McpScreenToolCatalog {

    private McpScreenToolCatalog() {}

    public static List<String> reads() {
        return List.of(McpShapedSqlTool.NAME, McpShapedColumnsTool.NAME, McpTablePreviewTool.NAME,
                McpSavedSqlTools.LIST, McpSavedSqlTools.RUN, McpMyRecordTools.LIST_VOCS,
                McpMyRecordTools.GET_VOC, McpMyRecordTools.MARK_VOC_SEEN, McpMyRecordTools.LIST_RELEASE_REQUESTS, McpMyRecordTools.GET_RELEASE_REQUEST,
                McpMyRecordTools.LIST_DECIDABLE, McpExportTools.QUERY,
                McpExportTools.ANSWER_ITEM, McpInquiryPurposeTools.GET, McpInquiryPurposeTools.LIST_UNDECLARED,
                McpReleaseRequestTools.FOR_RESULT, McpReportTools.LIST, McpReportTools.READ,
                McpReportFileTools.EXPORT_PPTX, McpReportFileTools.PLAN_PPTX, McpReportFileTools.EXPORT_HTML,
                McpReportFileTools.READ_FORMATS,
                McpNotificationResponseTools.READ,
                McpQuestionTools.LIST, McpQuestionTools.GET, McpQuestionTools.BRANCHES, McpQuestionTools.ASSIGNEES,
                McpPipelinePreviewTool.NAME);
    }

    public static List<String> writes() {
        return List.of(McpSavedSqlTools.SAVE, McpSavedSqlTools.UPDATE, McpSavedSqlTools.SHARE, McpSavedSqlTools.UNSHARE,
                McpSavedSqlTools.DELETE, McpSavedSqlFolderTools.CREATE, McpSavedSqlFolderTools.RENAME,
                McpSavedSqlFolderTools.DELETE, McpSavedSqlFolderTools.MOVE, McpInquiryPurposeTools.CHOOSE,
                McpInquiryPurposeTools.DECLARE,
                McpReleaseRequestTools.REQUEST, McpReleaseRequestTools.CANCEL, McpReleaseRequestTools.APPROVE,
                McpReleaseRequestTools.REJECT, McpReleaseRequestTools.REVOKE, McpMyRecordTools.REPLY_VOC,
                McpMyRecordTools.WITHDRAW_VOC, McpNotificationResponseTools.REPORT, McpReportTools.DELETE,
                McpQuestionTools.ANSWER, McpQuestionTools.FORWARD, McpQuestionTools.CLOSE);
    }

    /**
     * 앱 전용이 아니라 모델에게도 내는 화면 도구 — 사람이 채팅에서 시키면 에이전트가 하는 일이다. 쓰는 것도 사람에게 묻는 것은
     * 같다(MSF-SC6). quvi-data 의 chat Orchestrator 에는 내지 않는다: 그 채팅은 web_quvi 의 화면이 이 일을 한다.
     */
    public static List<String> forModel() {
        return List.of(McpTablePreviewTool.NAME, McpMyRecordTools.LIST_VOCS, McpMyRecordTools.GET_VOC, McpMyRecordTools.MARK_VOC_SEEN,
                McpMyRecordTools.REPLY_VOC, McpMyRecordTools.WITHDRAW_VOC, McpMyRecordTools.LIST_RELEASE_REQUESTS,
                McpMyRecordTools.GET_RELEASE_REQUEST, McpMyRecordTools.LIST_DECIDABLE, McpReportTools.LIST,
                McpReleaseRequestTools.CANCEL,
                McpReleaseRequestTools.APPROVE, McpReleaseRequestTools.REJECT, McpReleaseRequestTools.REVOKE,
                McpNotificationResponseTools.READ, McpNotificationResponseTools.REPORT,
                McpSavedSqlTools.LIST, McpSavedSqlTools.SAVE, McpSavedSqlTools.UPDATE, McpSavedSqlTools.SHARE,
                McpSavedSqlTools.UNSHARE, McpSavedSqlTools.DELETE, McpSavedSqlFolderTools.CREATE,
                McpSavedSqlFolderTools.RENAME, McpSavedSqlFolderTools.DELETE, McpSavedSqlFolderTools.MOVE,
                McpReleaseRequestTools.FOR_RESULT, McpInquiryPurposeTools.LIST_UNDECLARED);
    }

    public static List<String> names() {
        return Stream.concat(reads().stream(), writes().stream()).toList();
    }
}
