package com.daquv.quvi.service.mcp.server;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import com.daquv.quvi.config.bootstrap.SeedManifest;
import com.daquv.quvi.service.audit.AuditActionKind;
import com.daquv.quvi.service.audit.AuditLogFile;
import com.daquv.quvi.service.audit.AuditOrigin;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 데이터 표면의 Audit Log 도구 둘 — 읽기(ReadAuditLog)와 내려받기(ExportAuditLog) — 의 이름·설명·입력 스키마. 둘 다 Audit Log 을
 * 읽는 역할에게만 선다.
 *
 * <p>설명의 독자는 handler 코드를 못 보는 밖의 client 다 — 사람을 대신한 agent 와 기록을 모으는 시스템(SIEM)이 같은 도구를 부른다.
 * 내려받기의 칸 목록과 줄 상한은 {@link AuditLogFile} 의 것을 그대로 읽어 쓴다: 설명에 따로 적으면 칸이 늘 때 설명만 남는다.
 */
public final class McpAuditLogCatalog {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    public static final String TOOL_EXPORT_AUDIT_LOG = "ExportAuditLog";
    /** operator tools 의 같은 이름 도구 그대로 — 같은 handler 가 돌고, 설명·인자도 그 seed 의 것이다. */
    public static final String TOOL_READ_AUDIT_LOG = ToolName.READ_AUDIT_LOG.wire();

    static final String ARG_VIEW = "view";
    static final String ARG_ACTOR = "actor";
    static final String ARG_ACTION_KIND = "actionKind";
    static final String ARG_TARGET = "target";
    static final String ARG_FROM = "from";
    static final String ARG_TO = "to";
    static final String ARG_ALLOWED = "allowed";
    static final String ARG_CHANNEL = "channel";

    static final String VIEW_CHANGES = "changes";
    static final String VIEW_ALL = "all";
    static final List<String> VIEWS = List.of(VIEW_ALL, VIEW_CHANGES);
    static final List<String> KINDS = Arrays.stream(AuditActionKind.values()).map(Enum::name).toList();

    private McpAuditLogCatalog() {}

    public static List<String> names() {
        return List.of(TOOL_READ_AUDIT_LOG, TOOL_EXPORT_AUDIT_LOG);
    }

    /**
     * seed 의 정의를 그대로 낸다 — seed 의 tool 은 제품 것이라 어느 Branch 에서나 같다. Branch 의 tool 행을 읽으면 이 표면이 pin 하지
     * 않는 version 을 골라야 한다.
     */
    static ObjectNode readTool() {
        ObjectNode tool = MAPPER.createObjectNode();
        tool.put("name", TOOL_READ_AUDIT_LOG);
        tool.put("description", SeedManifest.readSeededToolDescriptions().get(TOOL_READ_AUDIT_LOG));
        try {
            tool.set("inputSchema", MAPPER.readTree(SeedManifest.readSeededToolParameters().get(TOOL_READ_AUDIT_LOG)));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("seed 의 " + TOOL_READ_AUDIT_LOG + " parameters 를 읽지 못했다", e);
        }
        return tool;
    }

    static ObjectNode exportTool() {
        ObjectNode schema = McpExportTools.schema();
        ObjectNode props = McpExportTools.properties(schema);
        ObjectNode view = props.putObject(ARG_VIEW).put("type", "string").put("default", VIEW_ALL)
                .put("description", "all: every line. changes: only lines whose actionKind is not LOGIN, READ or "
                        + "OTHER, plus every blocked line");
        enumOf(view, VIEWS);
        props.putObject(ARG_ACTOR).put("type", "string")
                .put("description", "The whole Actor, exactly as a line's actor shows it — a user ID, or what acted "
                        + "when no person did (e.g. IdP, prospector, assignment-condition)");
        ObjectNode kind = props.putObject(ARG_ACTION_KIND).put("type", "string")
                .put("description", "SUGGEST: a Suggestion the answering agent made, or an operator handling one. "
                        + "GOVERNANCE: approval policy or Semantic Table Owner. WRITE: a statement ExecuteSql or a "
                        + "Data Endpoint received that is not read-only — refused, asked, declined, approved or run. "
                        + "LOGIN: login and logout. READ: a recorded read — a Semantic Layer definition opened on a "
                        + "screen, an MCP agent's read tool, or an operator opening someone else's conversation");
        enumOf(kind, KINDS);
        props.putObject(ARG_TARGET).put("type", "string")
                .put("description", "Part of the Target or of the request summary, case-insensitive — a user ID, a "
                        + "Semantic Table or Expression name, a path or a workflowId");
        props.putObject(ARG_FROM).put("type", "string").put("format", "date")
                .put("description", "First day, inclusive, like 2026-09-15, in the server's time as loggedAt is");
        props.putObject(ARG_TO).put("type", "string").put("format", "date")
                .put("description", "Last day, inclusive");
        props.putObject(ARG_ALLOWED).put("type", "boolean")
                .put("description", "false: only blocked lines; true: only allowed ones. Omit for both");
        ObjectNode channel = props.putObject(ARG_CHANNEL).put("type", "string")
                .put("description", "Where the request came from. Choosing one leaves out every line recorded with no "
                        + "request");
        enumOf(channel, AuditOrigin.CHANNELS);
        McpExportTools.formatProperty(schema);

        String columns = AuditLogFile.COLUMNS.stream().map(AuditLogFile.Column::name).collect(Collectors.joining(", "));
        ObjectNode tool = MAPPER.createObjectNode();
        tool.put("name", TOOL_EXPORT_AUDIT_LOG);
        tool.put("description",
                "Hands out the Audit Log's lines as a CSV or XLSX file — read-only: every line that matches, as "
                + "recorded, never summarized or folded (who changed what, who tried and was blocked, who signed in, "
                + "who opened someone else's conversation). For checking the record itself, or for a system that "
                + "collects it. A System Admin, Access Admin or Auditor gets every line; a Universe Admin only lines "
                + "whose Actor or Target is a person of their own Universe, and none without one; anyone else is "
                + "refused. The result is a resource_link: read it with resources/read on this server with the same "
                + "token within a day — the file is made then, under the reader's range at that moment. One row per "
                + "line, oldest first, with the columns " + columns + " (origin columns are empty on a line recorded "
                + "with no request). At most " + AuditLogFile.MAX_ROWS + " lines: a file cut there is named with _first"
                + AuditLogFile.MAX_ROWS + " before its extension — export again from its last loggedAt's day for the "
                + "rest (lines of that day repeat; auditLogId tells them apart). A file over "
                + (McpExportFiles.MAX_FILE_BYTES / (1024 * 1024)) + " MB is refused, never cut: narrow the period or "
                + "the filters. An unknown view, actionKind or channel is rejected, not ignored.");
        tool.set("inputSchema", schema);
        return tool;
    }

    private static void enumOf(ObjectNode property, List<String> values) {
        ArrayNode allowed = property.putArray("enum");
        values.forEach(allowed::add);
    }
}
