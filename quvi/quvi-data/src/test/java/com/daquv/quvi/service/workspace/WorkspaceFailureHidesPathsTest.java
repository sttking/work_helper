package com.daquv.quvi.service.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.common.tool.workspace.WriteFileHandler;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — a workspace file tool that fails tells why without the workspace's absolute path; the container's
 *          directory layout and the userId·sessionId folder names never reach the model, the console or an MCP client.
 */
class WorkspaceFailureHidesPathsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path root;

    private SessionWorkspaceService ws;

    @BeforeEach
    void workspaceAtRoot() {
        ws = SessionWorkspaceService.at(root, 4 * 1024 * 1024, 7);
    }

    private Path file() {
        return root.resolve("u").resolve("s-1").resolve("outputs").resolve("x.csv");
    }

    @Test
    void aFileSystemExceptionGivesItsReasonOnly() {
        assertThat(ws.failureReason(new FileSystemException(file().toString(), null, "No space left on device")))
                .isEqualTo("No space left on device");
        assertThat(ws.failureReason(new AccessDeniedException(file().toString())))
                .isEqualTo("AccessDeniedException");
        assertThat(ws.failureReason(new UncheckedIOException(new FileSystemException(file().toString(), null, "Not a directory"))))
                .isEqualTo("Not a directory");
    }

    @Test
    void aWorkspacePathInsideAnyOtherMessageIsMasked() {
        String reason = ws.failureReason(new IllegalStateException("Can't open the specified file: '" + file() + "'"));

        assertThat(reason).isEqualTo("Can't open the specified file: '(workspace)'");
    }

    @Test
    void writeFileBlockedByAFileWhereItsFolderGoes_saysSoWithoutThePath() throws Exception {
        Path outputs = root.resolve("u").resolve("s-1").resolve("outputs");
        Files.createDirectories(outputs);
        Files.writeString(outputs.resolve("site"), "a file, not a folder");
        AgentState state = new AgentState();
        state.agentContext().setUserId("u");
        state.setSessionId("s-1");

        String out = new WriteFileHandler<AgentState>(ws)
                .execute(state, "WriteFile", Map.of("name", "site/book.xlsx",
                        "sheets", List.of(Map.of("rows", List.of(List.of("hi"))))));

        assertThat(JSON.readValue(out, Map.class).get("success")).isEqualTo(false);
        assertThat(out).contains("not a folder").doesNotContain(root.toString()).doesNotContain("s-1");
    }

    @Test
    void aMessageWithoutAPathIsKept() {
        assertThat(ws.failureReason(new IOException("Invalid header signature"))).isEqualTo("Invalid header signature");
        assertThat(ws.failureReason(new IOException())).isEqualTo("IOException");
    }
}
