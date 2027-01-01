package com.daquv.quviagent.runtime.tool.apps;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.apps.AppSaves;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.runtime.tool.canvas.CanvasScreen;
import com.daquv.quviagent.runtime.tool.canvas.SaveAsAppTool;
import com.daquv.quviagent.workspace.CanvasPages;
import com.daquv.quviagent.workspace.Workspace;

import lombok.extern.slf4j.Slf4j;

/**
 * LoadAppReportVersion — 앱의 Report Version 하나(번호를 빼면 앱이 지금 쓰는 정의)를 작업 공간 {@code outputs/} 의 폴더로 쓰고 Canvas 에 초안으로 연다. 앱은 바꾸지 않는다:
 * 불러오기는 저장이 아니고, 사람이 그 초안을 {@code SaveAsApp} 으로 저장해야 지금 것이 된다(그 저장이 바뀌기 전 정의를 남긴다).
 */
@Slf4j
public final class LoadAppReportVersionTool implements ToolHandler {

    public static final String NAME = "LoadAppReportVersion";

    private final Workspace files;
    private final String userId;
    private final String sessionId;
    private final AppSaves saves;

    public LoadAppReportVersionTool(Workspace files, String userId, String sessionId, AppSaves saves) {
        this.files = files;
        this.userId = userId;
        this.sessionId = sessionId;
        this.saves = saves;
    }

    public static ToolDefinition definition() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("appId", Map.of("type", "string", "description", "The app's address word — /app/<appId>"));
        properties.put("version", Map.of("type", "integer", "minimum", 1, "description", "A version number from "
                + ListAppReportVersionsTool.NAME + ". Leave it out to open the definition the app has now"));
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("required", List.of("appId"));
        schema.put("properties", properties);
        return ToolDefinition.builder()
                .name(NAME)
                .description("Opens one Report Version of an app (a number from " + ListAppReportVersionsTool.NAME
                        + ") in the Canvas as a draft, to look at or to go back to — or, with no version, the definition "
                        + "the app has now, which is how an app that keeps no Report Version (copied, imported or moved "
                        + "from a report) is opened to be changed. If loading fails, say so: never rebuild the screen "
                        + "yourself and call it loaded. Loading is not a save: the app "
                        + "itself is not changed, and nobody else sees the draft. The definition's files are written to "
                        + "a folder under outputs/ and that folder's index.html is handed to the user's screen — do not "
                        + "call OpenInCanvas for it; say it was handed to the screen, not that it opened. To make it the "
                        + "app again, the user asks to save it: call " + SaveAsAppTool.NAME + " with the id, name, tools "
                        + "and page this returns — that save asks the user to approve, and keeps the definition it "
                        + "replaces as a Report Version. You may change the draft first, as any draft. Data is not part "
                        + "of a Report Version: the draft reads today's rows. Only an app the user may change; an "
                        + "operator who loads another person's app cannot save over it in a conversation (only its "
                        + "owner does) — they may save it under a new address of their own. Returns appId, version (absent for the current definition), "
                        + "page (the draft's entry file), name, tools, fileCount, opened (false with notOpened when "
                        + "the folder is too large for the Canvas, which also keeps it from being saved as a draft) "
                        + "and owner")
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
        Object appIdArg = arguments == null ? null : arguments.get("appId");
        if (!(appIdArg instanceof String raw) || raw.isBlank()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "appId (the app's address word) is required");
        }
        String appId = raw.strip();
        Object requested = arguments.get("version");
        if (requested != null && (!(requested instanceof Number n) || n.longValue() < 1)) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "version must be a number from "
                    + ListAppReportVersionsTool.NAME + " — or left out for the app's current definition");
        }
        Optional<AppSaves.LoadedVersion> loaded = requested == null
                ? saves.currentDefinition(userId, appId)
                : saves.reportVersion(userId, appId, ((Number) requested).longValue());
        if (loaded.isEmpty()) {
            return saves.reportVersions(userId, appId).isEmpty()
                    ? ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "No app '" + appId + "' that you may change.")
                    : ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "App '" + appId + "' keeps no Report Version "
                            + requested + " — read the numbers with " + ListAppReportVersionsTool.NAME + ".");
        }
        AppSaves.LoadedVersion version = loaded.get();
        String folder = appId + (version.number() == null ? "-current" : "-version-" + version.number());
        String entry = Workspace.OUTPUT_DIR + "/" + folder + "/index.html";
        try {
            for (Map.Entry<String, String> file : version.files().entrySet()) {
                files.write(userId, sessionId, folder + "/" + file.getKey(), file.getValue().getBytes(StandardCharsets.UTF_8));
            }
        } catch (IOException | IllegalArgumentException e) {
            log.warn("LoadAppReportVersion '{}' {} could not write its files: {}", appId, folder, e.toString());
            return ToolResponse.error(ToolResponse.FILE_WRITE_ERROR,
                    "Could not write the Report Version's files: " + files.failureReason(e));
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("appId", appId);
        if (version.number() != null) {
            data.put("version", version.number());
        }
        data.put("page", entry);
        data.put("name", version.name());
        data.put("tools", version.tools());
        data.put("fileCount", version.files().size());
        data.put("owner", version.owner());
        try {
            if (CanvasPages.merged(files, userId, sessionId, entry).isEmpty()) {
                throw new IllegalArgumentException("the Report Version has no index.html");
            }
            control.emit(new OrchestratorEvent.EntryCompleted(control.workflowId(),
                    Entry.Canvas.file("canvas-" + UUID.randomUUID().toString().substring(0, 8), entry)));
            data.put("opened", true);
        } catch (IllegalArgumentException | IOException e) {
            data.put("opened", false);
            data.put("notOpened", e.getMessage());
        }
        String unchanged = "Loading is not a save: /app/" + appId + " is unchanged. ";
        if (!Boolean.TRUE.equals(data.get("opened"))) {
            data.put("note", unchanged + "The files are in the workspace but could not be opened in the Canvas, nor "
                    + "saved from there as a draft.");
        } else if (version.owner()) {
            data.put("note", unchanged + "Sent the user's screen a request to open the draft — do not claim it opened. "
                    + "When the user asks to make it the app again, call " + SaveAsAppTool.NAME + " with id '" + appId
                    + "', this name and tools, and page '" + entry + "'.");
        } else {
            data.put("note", unchanged + "Sent the user's screen a request to open the draft — do not claim it opened. "
                    + "It is another person's app, so a save in this conversation cannot replace it; the draft can be "
                    + "saved as a new app of the user's under another address.");
        }
        return ToolResponse.success(data);
    }
}
