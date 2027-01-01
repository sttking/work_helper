package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.agent.common.tool.ToolDispatcher;
import com.daquv.quvi.agent.factory.ComponentFactory;
import com.daquv.quvi.agent.factory.ToolSurface;
import com.daquv.quvi.agent.tool.ExecuteSqlState;
import com.daquv.quvi.config.QuviRuntimeConfiguration;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.agent.QuviRuntimeConfigurationProvider;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.inquirypurpose.InquiryPurposeGate;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.tool.ToolHandler;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — on the one door, a data tool reads the Semantic Layer of the live Branch the connection is pinned
 * to and says so in its result; when the pin moves it reads the new Branch, and a merged or closed Branch or one of
 * another Universe makes it read main with nothing said. The data surface of a deployment without the one door reads
 * main whatever the pin.
 *
 * Rule: MSF-OD4
 */
class McpOneDoorDataToolsReadTheBranchTest {

    private static final String USER = "u1";
    private static final Long UNIVERSE = 1L;
    private static final Long MAIN = 7L;

    private final AtomicInteger configBuilds = new AtomicInteger();
    private final List<Long> versionsSeen = new ArrayList<>();
    private final Map<Long, LayerVersion> versions = new HashMap<>();
    private McpDataPlaneService service;

    @BeforeEach
    void setUp() {
        AuditLogService auditLogService = mock(AuditLogService.class);
        ToolHandler<ExecuteSqlState> tool = new ToolHandler<>() {
            @Override
            public boolean canHandle(String toolName) {
                return true;
            }

            @Override
            public String execute(ExecuteSqlState state, String toolName, Map<String, Object> arguments) {
                versionsSeen.add(state.getVersionId());
                return "{\"success\":true}";
            }
        };
        ComponentFactory factory = mock(ComponentFactory.class);
        when(factory.buildDataToolSurface(any(), any(), any())).thenAnswer(inv -> new ToolSurface<>(List.of(),
                new ToolDispatcher<>(List.of(tool), auditLogService, ToolCallGate.ALLOW_ALL)));
        QuviRuntimeConfigurationProvider configProvider = mock(QuviRuntimeConfigurationProvider.class);
        when(configProvider.buildToolSurfaceConfiguration(anyString(), any(), any())).thenAnswer(inv -> {
            configBuilds.incrementAndGet();
            return QuviRuntimeConfiguration.builder().build();
        });
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(USER)).thenReturn(UNIVERSE);
        SlVersionService slVersions = mock(SlVersionService.class);
        LayerVersion main = version(MAIN, LayerVersion.MAIN_BRANCH_NAME, UNIVERSE, LayerVersionStatus.ACTIVE);
        when(slVersions.findMainVersionForUniverse(UNIVERSE)).thenReturn(Optional.of(main));
        when(slVersions.findVersionById(anyLong()))
                .thenAnswer(inv -> Optional.ofNullable(versions.get(inv.<Long>getArgument(0))));
        ToolPolicyService policy = mock(ToolPolicyService.class);
        when(policy.forSurface(anyString())).thenReturn(ToolCallGate.ALLOW_ALL);
        McpDataResponseTool responseTool = mock(McpDataResponseTool.class);
        when(responseTool.definition()).thenReturn(
                JsonMappers.DEFAULT.createObjectNode().put("name", McpDataResponseTool.TOOL));
        service = new McpDataPlaneService(configProvider, factory, settings, slVersions, policy, JsonMappers.DEFAULT, responseTool, auditLogService, InquiryPurposeGate.OPEN);
    }

    private LayerVersion version(Long id, String branch, Long universe, LayerVersionStatus status) {
        LayerVersion v = mock(LayerVersion.class);
        when(v.getVersionId()).thenReturn(id);
        when(v.getBranchName()).thenReturn(branch);
        when(v.getUniverseId()).thenReturn(universe);
        when(v.getStatus()).thenReturn(status);
        versions.put(id, v);
        return v;
    }

    private JsonNode call(McpSession session) {
        return service.callTool(session, USER, "ExecuteSql", Map.of("sql", "select 1"), true, USER);
    }

    private static JsonNode branchOf(JsonNode result) throws Exception {
        for (JsonNode item : result.path("content")) {
            JsonNode parsed = JsonMappers.DEFAULT.readTree(item.path("text").asText());
            if (parsed.has("branch")) {
                return parsed.get("branch");
            }
        }
        return null;
    }

    private static McpSession pinned(McpSurface surface, Long versionId, String name) {
        McpSession session = new McpSession("s1", surface, USER, UNIVERSE, 0L);
        session.pinBranch(versionId, name, false);
        return session;
    }

    @Test
    void aLiveBranchIsReadAndNamedInTheResult() throws Exception {
        version(20L, "fix-sales", UNIVERSE, LayerVersionStatus.ACTIVE);

        JsonNode result = call(pinned(McpSurface.ONE, 20L, "fix-sales"));

        assertThat(versionsSeen).containsExactly(20L);
        assertThat(branchOf(result)).isNotNull();
        assertThat(branchOf(result).path("name").asText()).isEqualTo("fix-sales");
        assertThat(branchOf(result).path("versionId").asLong()).isEqualTo(20L);
    }

    @Test
    void whenThePinMovesTheSurfaceIsBuiltAgainOnTheNewBranch() throws Exception {
        version(20L, "fix-sales", UNIVERSE, LayerVersionStatus.ACTIVE);
        version(21L, "fix-cost", UNIVERSE, LayerVersionStatus.PR_OPEN);
        McpSession session = pinned(McpSurface.ONE, 20L, "fix-sales");
        call(session);

        session.pinBranch(21L, "fix-cost", false);
        JsonNode result = call(session);

        assertThat(configBuilds).hasValue(2);
        assertThat(versionsSeen).containsExactly(20L, 21L);
        assertThat(branchOf(result).path("name").asText()).isEqualTo("fix-cost");
    }

    @Test
    void aMergedOrClosedBranchReadsMainAndSaysNothing() throws Exception {
        version(20L, "merged", UNIVERSE, LayerVersionStatus.MERGED);
        version(21L, "closed", UNIVERSE, LayerVersionStatus.CLOSED);

        JsonNode merged = call(pinned(McpSurface.ONE, 20L, "merged"));
        JsonNode closed = call(pinned(McpSurface.ONE, 21L, "closed"));

        assertThat(versionsSeen).containsExactly(MAIN, MAIN);
        assertThat(branchOf(merged)).isNull();
        assertThat(branchOf(closed)).isNull();
    }

    @Test
    void aBranchOfAnotherUniverseReadsMain() throws Exception {
        version(20L, "elsewhere", 2L, LayerVersionStatus.ACTIVE);

        JsonNode result = call(pinned(McpSurface.ONE, 20L, "elsewhere"));

        assertThat(versionsSeen).containsExactly(MAIN);
        assertThat(branchOf(result)).isNull();
    }

    @Test
    void withoutTheOneDoorTheDataSurfaceReadsMainWhateverThePin() throws Exception {
        version(20L, "fix-sales", UNIVERSE, LayerVersionStatus.ACTIVE);

        JsonNode result = call(pinned(McpSurface.DATA, 20L, "fix-sales"));

        assertThat(versionsSeen).containsExactly(MAIN);
        assertThat(branchOf(result)).isNull();
    }
}
