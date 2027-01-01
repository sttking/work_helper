package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.adapter.Workspace;
import com.daquv.quviagent.customcontext.TurnCustomContext;
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.SkillTool;
import com.daquv.quviagent.runtime.tool.WriteFileTool;
import com.daquv.quviagent.workspace.SessionWorkspaceService;
import com.daquv.quviagent.workspace.WorkspaceExtracts;

/**
 * invariant — an orchestrator that calls a tool by the name an argument had before gets nothing done and is told the name it has now.
 *
 * Rule: AGH-I42
 */
class RelayFormerArgumentsTest {

    private static final String PAGE = "<html><head></head></html>";

    @TempDir
    Path root;

    private final ToolGate gate = mock(ToolGate.class);
    private RelayTools relay;

    @BeforeEach
    void aConversationWithAPageASkillAndDataEndpoints() throws Exception {
        when(gate.listTools()).thenReturn(List.of(
                new McpToolSpec("EndpointRows", "", fields("endpointId", "limit"), null, false,
                        fields("endpointId", "columns", "rows", "truncated"), null),
                new McpToolSpec("EndpointList", "", fields(), null, true, fields("endpoints"), null)));
        SessionWorkspaceService files = SessionWorkspaceService.at(root, 1 << 20, 7);
        files.write("ann", "c-1", "a.html", PAGE.getBytes(StandardCharsets.UTF_8));
        OrchestratorInstructions.Built read = new OrchestratorInstructions.Built("", List.of(),
                List.of(new SkillTool.Held("monthly-close", "steps")), Map.of(), List.of());
        RelayTools.Services services = new RelayTools.Services(null, null, null, null, null, null, null, null, null,
                p -> false, (p, universe) -> false, 0, 0, 5, 1000, null, null, TurnCustomContext.Source.NONE);
        relay = new RelayTools(services, "ann", 1L, ZoneId.of("UTC"), gate, () -> new WorkflowControl("w1", e -> { }),
                new Workspace(files, mock(WorkspaceExtracts.class), "ann"), "c-1", name -> false,
                name -> false, null, products -> read, List::of, () -> { });
    }

    private static Map<String, Object> fields(String... names) {
        Map<String, Object> properties = new LinkedHashMap<>();
        for (String name : names) {
            properties.put(name, Map.of());
        }
        return Map.of("type", "object", "properties", properties);
    }

    @Test
    void writeFileByQueriesLeavesThePageAndNamesEndpoints() throws Exception {
        String refused = relay.call("t1", WriteFileTool.NAME, Map.of("name", "a.html", "queries", List.of("q1")));

        assertThat(refused).contains("INVALID_ARGUMENT").contains("'queries'").contains("endpoints, ");
        assertThat(Files.readString(root.resolve("ann").resolve("c-1").resolve("outputs").resolve("a.html"))).isEqualTo(PAGE);
        verify(gate, never()).call(any(), any(), any(), any());
    }

    @Test
    void skillByNameLoadsNothingAndNamesSkill() {
        assertThat(relay.call("t1", SkillTool.NAME, Map.of("name", "monthly-close")))
                .contains("INVALID_ARGUMENT").contains("'name'").contains("Its arguments are skill.").doesNotContain("steps");
        assertThat(relay.call("t2", SkillTool.NAME, Map.of("skill", "monthly-close"))).contains("steps");
    }
}
