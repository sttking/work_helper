package com.daquv.quviagent.runtime.tool.apps;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.apps.AppTransfers;
import com.daquv.quviagent.apps.ReportConversions;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.workspace.SessionWorkspaceService;

/**
 * invariant — ExportApp hands the person their app as one file under outputs/, the turn's download, and an app that is not
 * theirs is answered without any file.
 *
 * Rule: QAP-C18
 */
class ExportAppToolTest {

    @TempDir
    Path root;

    private SessionWorkspaceService workspace;
    private AppTransfers transfers;
    private ExportAppTool tool;

    @BeforeEach
    void setUp() {
        workspace = SessionWorkspaceService.at(root, 1024 * 1024, 7);
        transfers = mock(AppTransfers.class);
        ReportConversions.DataSurface surface = (name, arguments) -> {
            throw new ReportConversions.Refused("not reached in this test");
        };
        tool = new ExportAppTool(workspace, "ann", "s1", transfers, surface);
    }

    @Test
    void theAppBecomesOneFileUnderOutputs() throws Exception {
        byte[] file = "{\"format\":\"quvi-app\"}".getBytes(StandardCharsets.UTF_8);
        when(transfers.export(eq("ann"), eq("sales"), any())).thenReturn(new AppTransfers.Exported("sales", "Sales",
                file, 4, List.of("endpoint-000000000001"), List.of()));

        String result = tool.execute(mock(WorkflowControl.class), "c1", ExportAppTool.NAME, Map.of("appId", "sales"));

        assertThat(ToolResponse.isError(result)).isFalse();
        assertThat(result).contains("\"name\":\"outputs/sales.quvi-app.json\"", "\"fileCount\":4",
                "\"dataEndpoints\":[\"endpoint-000000000001\"]");
        Path written = workspace.resolveOutput("ann", "s1", "outputs/sales.quvi-app.json").orElseThrow();
        assertThat(Files.readAllBytes(written)).isEqualTo(file);
    }

    @Test
    void anAppThatIsNotThePersonsWritesNoFile() throws Exception {
        when(transfers.export(eq("ann"), eq("shared"), any()))
                .thenThrow(new AppTransfers.Rejected(AppTransfers.Kind.NOT_FOUND, "you have no app at /app/shared"));

        String result = tool.execute(mock(WorkflowControl.class), "c1", ExportAppTool.NAME, Map.of("appId", "shared"));

        assertThat(ToolResponse.codeOf(result)).isEqualTo(ToolResponse.PRECONDITION_NOT_MET);
        assertThat(workspace.list("ann", "s1")).isEmpty();
    }
}
