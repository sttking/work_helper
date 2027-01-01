package com.daquv.quviagent.runtime.tool.canvas;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.workspace.CanvasElementIds;
import com.daquv.quviagent.workspace.CanvasPages;
import com.daquv.quviagent.workspace.Workspace;
import lombok.extern.slf4j.Slf4j;

/**
 * LoadFromCanvas — 사람의 Canvas 에 어느 탭이 서 있고 어느 것이 앞에 있는지 화면에 물어, 그 파일의 이름들을 돌려준다. 이 quring 의
 * Canvas 는 작업 공간의 파일만 보이므로 복사할 것이 없다.
 */
@Slf4j
public final class LoadFromCanvasTool implements ToolHandler {

    public static final String NAME = "LoadFromCanvas";

    private final Workspace files;
    private final String userId;
    private final String sessionId;
    private final long waitMs;

    /** @param waitMs 화면이 탭을 말하기를 기다리는 시간 */
    public LoadFromCanvasTool(Workspace files, String userId, String sessionId, long waitMs) {
        this.files = files;
        this.userId = userId;
        this.sessionId = sessionId;
        this.waitMs = waitMs;
    }

    public static ToolDefinition definition() {
        return ToolDefinition.builder()
                .name(NAME)
                .description("Tells which tabs the user's Canvas (the pane beside the conversation) has and which one is "
                        + "in front, so you can read or change what they see. A tab shows a file of the workspace, so nothing "
                        + "is copied — only file names are returned. Call it only when the user refers to what is "
                        + "open ('this screen', 'this page', 'the other tab'); then read and change the files with Bash, and show the "
                        + "result with OpenInCanvas, which reads the file again in its own tab. Returns canvasOpen (false when the "
                        + "pane is closed; its tabs stay), tabs (every open "
                        + "tab's file, in the order they stand), page (the file of the tab in front, while the pane is "
                        + "closed of the one they viewed last, or of name; absent when "
                        + "no tab is in front — then pick one of tabs and call again with name), kind (file, or "
                        + "answer for a tab that shows an answer of this conversation, named answer: and its title, which has no files), copied (false — "
                        + "the files are already here), files (names to read with Bash, for a page also those of its folder; "
                        + "its entry file's elements carry data-qid marks, the "
                        + "same qid the screen names them by) and changed — the files that differ from what the "
                        + "workspace held before this call: read again only those; an empty changed means the files are "
                        + "as you last read or wrote them. CANVAS_EMPTY: no tab is open. FILE_NOT_FOUND: the file is no "
                        + "longer in the workspace. SCREEN_DID_NOT_ANSWER: the browser did not answer in time — which tab is in "
                        + "front is not known; ask the user, or give name")
                .parameters(Map.of("type", "object", "properties", Map.of("name", Map.of("type", "string",
                        "description", "A tab's file, as tabs named it. Omit for the tab in front; with name the screen is "
                                + "not asked and canvasOpen and tabs are absent"))))
                .build();
    }

    @Override
    public boolean canHandle(String toolName) {
        return NAME.equals(toolName);
    }

    @Override
    public String execute(WorkflowControl control, String toolCallId, String toolName, Map<String, Object> arguments) {
        Map<String, Object> data = new LinkedHashMap<>();
        String page = arguments.get("name") instanceof String name && !name.isBlank() ? name.strip() : null;
        if (page == null) {
            CanvasScreen.Tabs open = CanvasScreen.tabs(control, null, waitMs);
            if (open.error() != null) {
                return open.error();
            }
            if (open.tabs().isEmpty()) {
                return ToolResponse.error(CanvasScreen.CANVAS_EMPTY, "No tab is open in the user's Canvas.");
            }
            data.put("canvasOpen", open.open());
            data.put("tabs", open.names());
            page = open.shown();
            if (page == null) {
                data.put("note", "No tab of the Canvas is in front on the user's screen right now. Pick one of tabs and call "
                        + "again with name, or ask the user which they mean.");
                return ToolResponse.success(data);
            }
        }
        if (page.startsWith(CanvasScreen.ANSWER)) {
            data.put("page", page);
            data.put("kind", "answer");
            data.put("note", "The tab shows an answer of this conversation. There is no file to read; the words are in the conversation.");
            return ToolResponse.success(data);
        }
        try {
            data.put("page", page);
            data.put("kind", "file");
            data.put("copied", false);
            return CanvasPages.isPage(page) ? pageFiles(data, page) : oneFile(data, page);
        } catch (IllegalArgumentException e) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, e.getMessage());
        } catch (IOException e) {
            log.warn("LoadFromCanvas failed: {}", e.toString());
            return ToolResponse.error(ToolResponse.FILE_READ_ERROR, "Could not read the files of '" + page + "': " + files.failureReason(e));
        }
    }

    private String pageFiles(Map<String, Object> data, String page) throws IOException {
        String entry = CanvasPages.entryOf(page);
        List<Workspace.Entry> found = CanvasPages.files(files, userId, sessionId, entry);
        if (found.isEmpty()) {
            return gone(page);
        }
        boolean stamped = stampEntry(entry);
        data.put("files", found.stream().map(Workspace.Entry::name).toList());
        data.put("changed", stamped ? List.of(found.get(0).name()) : List.of());
        return ToolResponse.success(data);
    }

    // 사람이 연 첨부는 outputs/ 밖에 있다.
    private String oneFile(Map<String, Object> data, String name) throws IOException {
        if (files.resolve(userId, sessionId, name).isEmpty()) {
            return gone(name);
        }
        data.put("files", List.of(name));
        data.put("changed", List.of());
        return ToolResponse.success(data);
    }

    private static String gone(String name) {
        return ToolResponse.error(ToolResponse.FILE_NOT_FOUND, "The Canvas file '" + name + "' is no longer in the workspace.");
    }

    // 화면에 줄 때 진입 파일에 붙는 것과 같은 표식을 소스에도 붙인다 — 화면이 가리킨 qid 를 모델이 소스에서 찾게.
    private boolean stampEntry(String entry) throws IOException {
        Optional<Path> file = files.resolveOutput(userId, sessionId, entry);
        if (file.isEmpty()) {
            return false;
        }
        String html = Files.readString(file.get(), StandardCharsets.UTF_8);
        String stamped = CanvasElementIds.stamp(html);
        if (stamped == html) {
            return false;
        }
        files.write(userId, sessionId, entry, stamped.getBytes(StandardCharsets.UTF_8));
        return true;
    }
}
