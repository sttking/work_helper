package com.daquv.quvi.service.mcp.server;

import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;

/**
 * 화면이 부르는 데이터 도구가 {@code tools/list} 의 {@code _meta["com.daquv.quvi/role"]} 로 밝히는 자리 이름 — 화면은 도구 이름이 아니라 이
 * 이름으로 도구를 찾는다. 이름은 한번 내놓으면 client 가 읽으니 바꾸지 않고, 도구의 이름과 겹치지 않는다(소문자·점·줄표).
 */
public final class McpToolRoles {

    private static final Map<String, String> BY_TOOL = byTool();

    private McpToolRoles() {
    }

    /** 그 도구의 자리 이름 — 밝히지 않은 도구면 null. 도구 이름은 대소문자를 가린다. */
    public static String of(String tool) {
        return tool == null ? null : BY_TOOL.get(tool);
    }

    public static Map<String, String> all() {
        return BY_TOOL;
    }

    private static Map<String, String> byTool() {
        Map<String, String> roles = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        roles.put("ListTables", "tables.list");
        roles.put("GetTableSchema", "tables.schema");
        roles.put("RetrieveCodeMapping", "code-mapping.lookup");
        roles.put("ExecuteSql", "sql.execute");
        roles.put(McpShapedSqlTool.NAME, "sql.shaped");
        roles.put(McpShapedColumnsTool.NAME, "tables.shaped-columns");
        roles.put(McpTablePreviewTool.NAME, "table.preview");
        roles.put(McpExportTools.QUERY, "export.sql");
        roles.put(McpExportTools.ANSWER_ITEM, "export.answer-item");
        roles.put(McpSavedSqlTools.LIST, "saved-sql.list");
        roles.put(McpSavedSqlTools.RUN, "saved-sql.run");
        roles.put(McpSavedSqlTools.SAVE, "saved-sql.save");
        roles.put(McpSavedSqlTools.UPDATE, "saved-sql.update");
        roles.put(McpSavedSqlTools.SHARE, "saved-sql.share");
        roles.put(McpSavedSqlTools.UNSHARE, "saved-sql.unshare");
        roles.put(McpSavedSqlTools.DELETE, "saved-sql.delete");
        roles.put(McpSavedSqlFolderTools.CREATE, "saved-sql-folder.create");
        roles.put(McpSavedSqlFolderTools.RENAME, "saved-sql-folder.rename");
        roles.put(McpSavedSqlFolderTools.DELETE, "saved-sql-folder.delete");
        roles.put(McpSavedSqlFolderTools.MOVE, "saved-sql-folder.move");
        roles.put(McpInquiryPurposeTools.GET, McpInquiryPurposeTools.ROLE_POLICY);
        roles.put(McpInquiryPurposeTools.CHOOSE, McpInquiryPurposeTools.ROLE_CHOICE);
        roles.put(McpInquiryPurposeTools.LIST_UNDECLARED, "inquiry-purpose.undeclared");
        roles.put(McpInquiryPurposeTools.DECLARE, "inquiry-purpose.declare");
        roles.put(McpReleaseRequestTools.FOR_RESULT, "release.for-result");
        roles.put(McpReleaseRequestTools.REQUEST, "release.request");
        roles.put(McpPipelinePreviewTool.NAME, "pipeline.preview");
        return Collections.unmodifiableMap(roles);
    }
}
