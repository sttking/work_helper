package com.daquv.quviagent.runtime.tool.apps;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quviagent.apps.AppTransfers;
import com.daquv.quviagent.apps.ReportConversions;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.workspace.Workspace;

import lombok.extern.slf4j.Slf4j;

/**
 * ExportApp — 이 턴을 연 사람이 가진 앱 하나를 작업 공간 {@code outputs/} 의 JSON 파일 하나로 쓴다. 턴이 끝나면 답 밑의 내려받기가
 * 된다. 읽기다 — 그 사람의 앱도 Data Endpoint 도 바꾸지 않는다.
 */
@Slf4j
public final class ExportAppTool implements ToolHandler {

    public static final String NAME = "ExportApp";

    private final Workspace files;
    private final String userId;
    private final String sessionId;
    private final AppTransfers transfers;
    private final ReportConversions.DataSurface surface;

    /** @param surface 그 사람의 문 — 앱이 부르는 그 사람의 Data Endpoint 를 읽는다 */
    public ExportAppTool(Workspace files, String userId, String sessionId, AppTransfers transfers,
                         ReportConversions.DataSurface surface) {
        this.files = files;
        this.userId = userId;
        this.sessionId = sessionId;
        this.transfers = transfers;
        this.surface = surface;
    }

    public static ToolDefinition definition() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("appId", Map.of("type", "string", "description", "The app's address word — /app/<appId>"));
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("required", List.of("appId"));
        schema.put("properties", properties);
        return ToolDefinition.builder()
                .name(NAME)
                .description("Writes one app the user owns to a JSON file under outputs/ — attached under the "
                        + "answer when the turn ends — to keep, or to bring into another environment with "
                        + ImportAppTool.NAME + ". Read-only: the app and its Data Endpoints are not changed. Only an "
                        + "app the user owns: one shared with them, or one the product or their "
                        + "organization provides, is answered as not found — they copy it first and export the copy. "
                        + "The file holds the app's manifest, every file of its bundle, and for each Data Endpoint of "
                        + "the user's that the bundle names, its definition as written — question, SQL, parameters "
                        + "and whether it changes data. It holds no rows, no kept results, and not the owner, sharing, "
                        + "star or folder. Returns name (the file), sizeBytes, appId, fileCount, dataEndpoints (the "
                        + "endpoint ids carried) and notCarried — what the app calls that the file cannot carry, such "
                        + "as a Data Endpoint another person shared with the user; tell the user each")
                .parameters(schema)
                .build();
    }

    @Override
    public boolean canHandle(String toolName) {
        return NAME.equals(toolName);
    }

    @Override
    public String execute(WorkflowControl control, String toolCallId, String toolName, Map<String, Object> arguments) {
        if (userId == null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "No person opened this turn, so no app is theirs.");
        }
        Object appId = arguments == null ? null : arguments.get("appId");
        if (!(appId instanceof String id) || id.isBlank()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "appId (the app's address word) is required");
        }
        AppTransfers.Exported exported;
        try {
            exported = transfers.export(userId, id.strip(), surface);
        } catch (AppTransfers.Rejected e) {
            return ToolResponse.error(e.kind() == AppTransfers.Kind.NOT_FOUND ? ToolResponse.PRECONDITION_NOT_MET
                    : ToolResponse.MCP_TOOL_ERROR, e.getMessage());
        }
        try {
            Workspace.Entry entry = files.write(userId, sessionId, exported.appId() + ".quvi-app.json", exported.file());
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("name", entry.name());
            data.put("sizeBytes", entry.sizeBytes());
            data.put("appId", exported.appId());
            data.put("fileCount", exported.fileCount());
            data.put("dataEndpoints", exported.endpointIds());
            if (!exported.notCarried().isEmpty()) {
                data.put("notCarried", exported.notCarried());
            }
            return ToolResponse.success(data);
        } catch (IOException | RuntimeException e) {
            log.warn("ExportApp '{}' could not write its file: {}", exported.appId(), e.toString());
            return ToolResponse.error(ToolResponse.FILE_WRITE_ERROR,
                    "Could not write the app's file: " + files.failureReason(e));
        }
    }
}
