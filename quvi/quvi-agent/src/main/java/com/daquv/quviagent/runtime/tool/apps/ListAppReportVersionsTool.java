package com.daquv.quviagent.runtime.tool.apps;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.daquv.quviagent.apps.AppSaves;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.ToolResponse;

/**
 * ListAppReportVersions — 이 턴을 연 사람이 고칠 수 있는 앱 하나의 Report Version(저장마다 남은 정의) 목록을 읽는다. 쓰지 않는다.
 */
public final class ListAppReportVersionsTool implements ToolHandler {

    public static final String NAME = "ListAppReportVersions";

    private final String userId;
    private final AppSaves saves;

    public ListAppReportVersionsTool(String userId, AppSaves saves) {
        this.userId = userId;
        this.saves = saves;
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
                .description("Reads, without changing anything, the Report Versions of one app — the definition "
                        + "each save of the app left (its screen's files and the tools it declares), newest first. Use "
                        + "it when the user wants to see what an app looked like before, or to go back to an earlier "
                        + "one; open one in the Canvas with " + LoadAppReportVersionTool.NAME + ". Only an app the user "
                        + "may change: their own, or as an operator any person's — an app only shared with "
                        + "them, or one the product or their organization provides, is answered as not found. Returns "
                        + "appId, name, keeps (how many Report Versions the app keeps — the oldest goes beyond that) "
                        + "and versions: each with version (its number), name (the app's name then), savedAt (UTC), "
                        + "savedBy — OWNER, OPERATOR (an operator saved it in the owner's seat; tell the owner) or "
                        + "UNTRACKED (how the app was before its saves were kept, or as it was copied, imported or "
                        + "moved; who made it is not known) — and current (the app is that definition now)")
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
        Optional<AppSaves.ReportVersions> read = saves.reportVersions(userId, id.strip());
        if (read.isEmpty()) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "No app '" + id.strip() + "' that you may change "
                    + "— Report Versions are kept for apps a person owns, and shown to the owner and to operators.");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("appId", read.get().appId());
        data.put("name", read.get().name());
        data.put("keeps", read.get().keeps());
        data.put("versions", read.get().versions().stream().map(v -> {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("version", v.number());
            if (v.name() != null) {
                out.put("name", v.name());
            }
            out.put("savedAt", v.savedAt().toString() + "Z");
            out.put("savedBy", v.savedBy());
            out.put("current", v.current());
            return out;
        }).toList());
        return ToolResponse.success(data);
    }
}
