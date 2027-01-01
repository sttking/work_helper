package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.adapter.Workspace;
import com.daquv.quviagent.areas.AreaFiles;
import com.daquv.quviagent.areas.AreaTools;
import com.daquv.quviagent.customcontext.TurnCustomContext;
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.workspace.SessionWorkspaceService;
import com.daquv.quviagent.workspace.WorkspaceExtracts;

/**
 * invariant — on an orchestrator that brings its own tools, only the turns of the person who made the conversation are offered the
 * file tools, the Canvas tools and SaveResultToFile, and only those turns read a file of the conversation for a setting import. Result pages of a server that person
 * registered for themselves do not bring SaveResultToFile.
 *
 * Rule: SBX-I8 · MSV-I22
 */
class RelayFilesOfTheMakerTest {

    private static final String[] OF_THE_WORKSPACE = {"WriteFile", "SaveResultToFile", "OpenInCanvas", "LoadFromCanvas",
            "LookAtCanvas", "ControlCanvas"};

    @TempDir
    Path root;

    private final ToolGate gate = mock(ToolGate.class);
    private final AreaTools areas = mock(AreaTools.class);
    private final List<AreaFiles> given = new ArrayList<>();
    private SessionWorkspaceService files;

    @BeforeEach
    void aConversationOfAdaWithAFile() throws Exception {
        // 결과 표를 page 로 내는 데이터 서버의 도구 — SaveResultToFile 이 서는 조건이다.
        when(gate.listTools()).thenReturn(List.of(new McpToolSpec("ResultPage", "", fields("workflowId", "index"), null, true,
                fields("workflowId", "index", "columns", "rows", "hasMore"), null)));
        when(areas.handlers(any(), any(), any())).thenAnswer(call -> {
            given.add(call.getArgument(2));
            return List.of();
        });
        files = SessionWorkspaceService.at(root, 1 << 20, 7);
        files.write("ada", "c-1", "settings.json", "{}".getBytes(StandardCharsets.UTF_8));
    }

    private static Map<String, Object> fields(String... names) {
        return Map.of("type", "object", "properties", Stream.of(names).collect(Collectors.toMap(n -> n, n -> Map.of())));
    }

    private List<String> offeredTo(String person) {
        RelayTools.Services services = new RelayTools.Services(null, null, null, null, areas, null, null, null, null,
                p -> false, (p, universe) -> false, 0, 0, 5, 1000, null, null, TurnCustomContext.Source.NONE);
        return new RelayTools(services, person, 1L, ZoneId.of("UTC"), gate, () -> new WorkflowControl("w1", e -> { }),
                new Workspace(files, mock(WorkspaceExtracts.class), "ada"), "c-1", name -> false, name -> false, null,
                products -> OrchestratorInstructions.Built.EMPTY, List::of, () -> { })
                .specs().stream().map(McpToolSpec::name).toList();
    }

    @Test
    void theMakersTurnIsOfferedThemAndReadsAFileForAnImport() {
        assertThat(offeredTo("ada")).contains(OF_THE_WORKSPACE);
        assertThat(given).singleElement().isNotNull();
    }

    @Test
    void resultPagesOfTheMakersOwnServerDoNotBringSaveResultToFile() {
        when(gate.ofOwnServer("ResultPage")).thenReturn(true);

        assertThat(offeredTo("ada")).contains("WriteFile").doesNotContain("SaveResultToFile");
    }

    @Test
    void anotherParticipantsTurnIsOfferedNoneAndReadsNoFileForAnImport() {
        assertThat(offeredTo("bob")).doesNotContain(OF_THE_WORKSPACE);
        assertThat(given).containsExactly((AreaFiles) null);
    }
}
