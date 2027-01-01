package com.daquv.quviagent.runtime.tool.canvas;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.workspace.CanvasPages;
import com.daquv.quviagent.workspace.SessionWorkspaceService;
import com.daquv.quviagent.workspace.Workspace;
import lombok.extern.slf4j.Slf4j;

/**
 * OpenInCanvas — 작업 공간의 HTML 페이지나 파일, 또는 대화의 답을 화면의 Canvas 에 열라고 {@code canvas} Node 로 보내고, 탭이 섰는지 화면에 물어
 * 돌려준다. 파일을 바꾸지 않는다. 화면이 답하지 않아도 연 것은 남는다 — 사람이 대화를 열면 그 탭이 선다.
 */
@Slf4j
public final class OpenInCanvasTool implements ToolHandler {

    public static final String NAME = "OpenInCanvas";
    // 탭이 섰는지만 묻는다 — 보는 화면이 없는 턴(예약된 대화)이 페이지를 재는 만큼 기다리지 않게 짧게 둔다.
    private static final long MAX_WAIT_MS = 4_000;
    private static final int TITLE_MAX_CHARS = 60;

    private final Workspace files;
    private final String userId;
    private final String sessionId;
    private final long waitMs;

    /** @param waitMs 화면의 답을 기다리는 시간 — 그 가운데 4초까지만 쓴다 */
    public OpenInCanvasTool(Workspace files, String userId, String sessionId, long waitMs) {
        this.files = files;
        this.userId = userId;
        this.sessionId = sessionId;
        this.waitMs = Math.min(waitMs, MAX_WAIT_MS);
    }

    public static ToolDefinition definition() {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", Map.of("answer", Map.of("type", "string", "minLength", 1,
                "description", "Instead of name: opens the answer you are about to give in this turn. The value is the tab's "
                        + "title, a few words on what was asked, in the user's language"), "of", Map.of("type", "string", "minLength", 1,
                "description", "With answer only: opens that earlier answer of this conversation instead of this turn's. Take the "
                        + "id from passedAnswers in what the app told of the user's screen"), "name", Map.of("type", "string", "minLength", 1,
                "description", "The file, as ls shows it (under outputs/; otherwise FILE_NOT_FOUND). For a page in a folder, "
                        + "its entry file such as site/index.html")));
        return ToolDefinition.builder()
                .name(NAME)
                .description("Opens a file from outputs/, or your answer of this turn, in a new tab of the user's Canvas (the pane beside "
                        + "the conversation). Give name or answer, not both. The tab the user is viewing stays in "
                        + "front and the new one stands beside it; a file that already has a tab is read again in that tab. "
                        + "A closed Canvas opens with the new tab, except where it would cover the conversation (a phone) or "
                        + "something else stands beside it. Nothing is saved or changed. With answer the tab shows "
                        + "the very answer you write in the conversation: write it there in full as always, make no file for it, and call "
                        + "this before you write it, once in the turn. With answer and of an earlier answer the user did not get to "
                        + "see stands in the tab again: do not write it out once more. Open only what the user is to look at, one tab for "
                        + "each — not every file you made. To open or close the Canvas itself, or bring a tab to the front or close "
                        + "it, when the user asks, use ControlCanvas. Call it when "
                        + "the user wants to see the page you made, or a file they cannot reach from this answer, such as "
                        + "an earlier version; a file made in this turn needs no call, since it is attached under the "
                        + "answer. Any other file than .html opens as it is, to look at. Write the page with Bash first. A page in a folder is sent as one file with the "
                        + "stylesheets, scripts, pictures and fonts it references by relative path in that folder merged in, "
                        + "however many files the folder holds; when the page would pass 11 MB, large pictures are made smaller and what "
                        + "still does not fit is left out. Nothing else it loads is carried — the page runs without network access, so "
                        + "put the data it shows in the page. Returns sent, name, fileCount and, "
                        + "when the user's screen answered, opened (whether its tab stands), inFront (whether it is the tab the "
                        + "user has in front) and canvasOpen; without them, say it was handed to the screen, not that it opened")
                .parameters(schema)
                .build();
    }

    @Override
    public boolean canHandle(String toolName) {
        return NAME.equals(toolName);
    }

    @Override
    public String execute(WorkflowControl control, String toolCallId, String toolName, Map<String, Object> arguments) {
        String title = arguments.get("answer") instanceof String given ? oneLine(given) : "";
        boolean named = arguments.get("name") instanceof String file && !file.isBlank();
        if (named && !title.isEmpty()) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "Give name or answer, not both — call once for each tab.");
        }
        String of = arguments.get("of") instanceof String given && !given.isBlank() ? given.strip() : null;
        if (of != null && title.isEmpty()) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "of goes with answer (the tab's title), not with a file.");
        }
        if (!title.isEmpty()) {
            return send(control, Entry.Canvas.answer(newId(), title, of), CanvasScreen.ANSWER + title, Map.of());
        }
        if (!named) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT,
                    "name (a file under outputs/) or answer (a title for this turn's answer) is required");
        }
        String name = (String) arguments.get("name");
        try {
            if (!CanvasPages.isPage(name)) {
                return openFile(control, name);
            }
            Optional<CanvasPages.Page> page = CanvasPages.merged(files, userId, sessionId, name);
            if (page.isEmpty()) {
                return ToolResponse.error(ToolResponse.FILE_NOT_FOUND,
                        "'" + name + "' is not under outputs/ — write it with Bash first, and take the name from ls.");
            }
            String entry = Workspace.OUTPUT_DIR + "/" + CanvasPages.entryOf(name);
            return sendFile(control, entry, page.get().fileCount());
        } catch (IllegalArgumentException e) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, e.getMessage());
        } catch (IOException e) {
            log.warn("OpenInCanvas '{}' failed: {}", name, e.toString());
            return ToolResponse.error(ToolResponse.FILE_READ_ERROR, "Could not open '" + name + "': " + files.failureReason(e));
        }
    }

    private String openFile(WorkflowControl control, String name) {
        if (files.resolveOutput(userId, sessionId, name).isEmpty()) {
            return ToolResponse.error(ToolResponse.FILE_NOT_FOUND,
                    "'" + name + "' is not under outputs/ — take the name from ls.");
        }
        return sendFile(control, Workspace.OUTPUT_DIR + "/" + SessionWorkspaceService.outputPath(name), 1);
    }

    private String sendFile(WorkflowControl control, String entry, int fileCount) {
        return send(control, Entry.Canvas.file(newId(), entry), entry, Map.of("fileCount", fileCount));
    }

    /** @param tab 화면이 그 탭을 부르는 이름 */
    private String send(WorkflowControl control, Entry.Canvas canvas, String tab, Map<String, Object> more) {
        control.emit(new OrchestratorEvent.EntryCompleted(control.workflowId(), canvas));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("sent", true);
        data.put("name", tab);
        data.putAll(more);
        CanvasScreen.Tabs tabs = CanvasScreen.tabs(control, tab, waitMs);
        if (tabs.error() != null) {
            data.put("note", "The user's screen did not say whether it opened — do not claim it did. Its tab stands when the "
                    + "user has this conversation on screen.");
            return ToolResponse.success(data);
        }
        data.put("opened", tabs.names().contains(tab));
        data.put("inFront", tabs.open() && tab.equals(tabs.shown()));
        data.put("canvasOpen", tabs.open());
        return ToolResponse.success(data);
    }

    private static String newId() {
        return "canvas-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private static String oneLine(String given) {
        String line = given.strip().replaceAll("[\\s\\p{Cntrl}]+", " ");
        return line.length() <= TITLE_MAX_CHARS ? line : line.substring(0, line.offsetByCodePoints(0, line.codePointCount(0, TITLE_MAX_CHARS - 1))) + "…";
    }
}
