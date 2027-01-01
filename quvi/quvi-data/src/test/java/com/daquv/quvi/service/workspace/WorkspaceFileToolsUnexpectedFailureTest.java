package com.daquv.quvi.service.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.spy;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.common.tool.workspace.BashHandler;
import com.daquv.quvi.agent.common.tool.workspace.WriteFileHandler;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.fileextract.FileTextExtractor;
import com.daquv.quvi.service.workspace.TokenEstimator;
import com.daquv.quvi.service.workspace.ReadBudget;

/**
 * Purpose: invariant — a workspace file tool answers a file-system failure with its file error code, and lets any other
 *          failure reach the dispatcher instead of dressing it as a file error the model cannot fix.
 *
 * Rule: MSF-C12
 */
class WorkspaceFileToolsUnexpectedFailureTest {

    @TempDir
    Path root;

    private SessionWorkspaceService ws;

    @BeforeEach
    void workspaceWithAFile() throws Exception {
        ws = spy(SessionWorkspaceService.at(root, 4 * 1024 * 1024, 7));
        ws.write("u", "s-1", "a.txt", "hello".getBytes());
    }

    private static AgentState state() {
        AgentState s = new AgentState();
        s.agentContext().setUserId("u");
        s.setSessionId("s-1");
        return s;
    }

    @Test
    void anIllegalStateInTheWorkspaceIsNotAFileError() throws Exception {
        IllegalStateException defect = new IllegalStateException("defect");
        doThrow(defect).when(ws).write(any(), any(), any(), any());
        doThrow(defect).when(ws).list(any(), any());

        assertThatThrownBy(() -> new WriteFileHandler<AgentState>(ws)
                .execute(state(), "WriteFile", Map.of("name", "b.xlsx", "sheets", List.of(Map.of("rows", List.of())))))
                .isSameAs(defect);
        assertThatThrownBy(() -> new BashHandler<AgentState>(ws, new WorkspaceExtracts(new FileTextExtractor()),
                new ReadBudget(4096, TokenEstimator.fixed(1)))
                .execute(state(), "Bash", Map.of("command", "cat outputs/a.txt"))).isSameAs(defect);
    }

    @Test
    void anIoFailureIsAFileWriteError() throws Exception {
        doThrow(new UncheckedIOException(new IOException("No space left on device")))
                .when(ws).write(any(), any(), any(), any());

        String out = new WriteFileHandler<AgentState>(ws)
                .execute(state(), "WriteFile", Map.of("name", "b.xlsx", "sheets", List.of(Map.of("rows", List.of()))));

        assertThat(ToolResponse.errorCode(out)).isEqualTo(ToolResponse.FILE_WRITE_ERROR);
        assertThat(out).contains("No space left on device");
    }
}
