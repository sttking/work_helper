package com.daquv.quviagent.runtime.tool;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.workspace.FileBody;
import com.daquv.quviagent.workspace.SessionWorkspaceService;

/**
 * invariant — the tool changes a whiteboard on the file as it stands, so what the person saved before the call is still there, and never
 * writes over the attachment or over a result that stands under the name given with a template.
 *
 * Rule: SBX-I27
 */
class WriteFileWhiteboardTest {

    private static final String ATTACHED = """
            {"type":"excalidraw","version":2,"elements":[{"id":"mine","type":"rectangle","x":0,"y":0,"width":100,"height":50}],"appState":{},"files":{}}""";

    @TempDir
    Path root;

    private SessionWorkspaceService files;

    @BeforeEach
    void workspace() {
        files = SessionWorkspaceService.at(root, 1 << 20, 7);
    }

    private String write(Map<String, Object> arguments) {
        return new WriteFileTool(files, "u1", "c1").execute(new WorkflowControl("w1", e -> { }), "t1", WriteFileTool.NAME, arguments);
    }

    private static List<Map<String, Object>> box(String id) {
        return List.of(Map.of("id", id, "type", "rectangle", "x", 300, "y", 0, "text", "서버"));
    }

    private String read(String name) throws Exception {
        return Files.readString(files.resolve("u1", "c1", name).orElseThrow());
    }

    @Test
    void aNewWhiteboardIsMade_andTheNextCallAddsToItAsThePersonSavedIt() throws Exception {
        assertThat(write(Map.of("name", "plan.excalidraw", "shapes", box("api")))).contains("\"success\":true");
        Path standing = files.resolve("u1", "c1", "outputs/plan.excalidraw").orElseThrow();
        byte[] drawn = read("outputs/plan.excalidraw").replace("\"서버\"", "\"사람이 고침\"").getBytes(StandardCharsets.UTF_8);
        files.saveEdited("u1", "c1", "outputs/plan.excalidraw", SessionWorkspaceService.versionOf(standing), FileBody.of(drawn));

        assertThat(write(Map.of("name", "plan.excalidraw", "shapes", box("db")))).contains("\"success\":true");

        assertThat(read("outputs/plan.excalidraw")).contains("사람이 고침").contains("\"api\"").contains("\"db\"");
    }

    @Test
    void anAttachedWhiteboardStaysAsItIs_andAResultThatStandsIsNotStartedOver() throws Exception {
        files.put("u1", "c1", "board.excalidraw", FileBody.of(ATTACHED.getBytes(StandardCharsets.UTF_8)));

        assertThat(write(Map.of("name", "board.excalidraw", "shapes", box("api")))).contains("INVALID_ARGUMENT").contains("template");
        Map<String, Object> fromAttached = Map.of("name", "board.excalidraw", "template", "board.excalidraw", "shapes", box("api"));
        assertThat(write(fromAttached)).contains("\"success\":true");
        assertThat(read("outputs/board.excalidraw")).contains("\"mine\"").contains("\"api\"");
        assertThat(read("board.excalidraw")).isEqualTo(ATTACHED);

        assertThat(write(fromAttached)).contains("INVALID_ARGUMENT").contains("already stands");
        assertThat(write(Map.of("name", "board.excalidraw", "template", "outputs/board.excalidraw", "shapes", box("db")))).contains("\"success\":true");
        assertThat(read("outputs/board.excalidraw")).contains("\"mine\"").contains("\"api\"").contains("\"db\"");
    }

    @Test
    void shapesAreForAWhiteboardOnly_andAWhiteboardTakesNothingElse() throws Exception {
        assertThat(write(Map.of("name", "plan.excalidraw"))).contains("takes shapes");
        assertThat(write(Map.of("name", "plan.docx", "shapes", box("api")))).contains("INVALID_ARGUMENT");
        assertThat(write(Map.of("name", "plan.excalidraw", "shapes", List.of(Map.of("id", "nobody", "remove", true)))))
                .contains("INVALID_ARGUMENT").contains("shapes[0]");
        assertThat(files.list("u1", "c1")).isEmpty();
    }
}
