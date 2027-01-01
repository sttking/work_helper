package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.agent.tool.ToolState;
import static org.mockito.ArgumentMatchers.eq;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.agent.common.tool.ToolDispatcher;
import com.daquv.quvi.service.tool.ToolHandler;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.service.branchcontext.BranchContextService;
import com.daquv.quvi.config.QuviRuntimeConfiguration;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.fixture.LayerVersionFixtures;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.agent.factory.ComponentFactory;
import com.daquv.quvi.agent.factory.ToolSurface;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.agent.QuviRuntimeConfigurationProvider;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-10-02 MCP agent 의 첫 write 가 main 에서 branch 를 fork 했는데 응답은
 * {@code "updated"} 뿐이라, 사람이 {@code /mcp__quvi-data__branch} 에 넣을 이름을 서버 로그에서 찾아야 했다.
 * write 응답은 그 write 가 떨어진 branch 이름을 싣고, 이번 write 가 fork 했는지를 {@code created} 로 밝힌다.
 *
 * Rule: MSF-I9
 */
@ExtendWith(MockitoExtension.class)
class McpWriteBranchDisclosureTest {

    private static final Long UNIVERSE_ID = 952L;
    private static final String USER = "qv_demo";
    private static final String FORKED = "mcp-qv_demo-20261002-v0001";

    @Mock private QuviRuntimeConfigurationProvider configProvider;
    @Mock private ComponentFactory componentFactory;
    @Mock private BranchContextService branchContextService;
    @Mock private SlVersionService slVersionService;

    @Mock
    private ToolPolicyService toolPolicyService;
    @Mock
    private SettingService settingService;

    // 호출마다 시작점의 DB 를 푼다 — 비어 있으면 시작점 없이 돈다
    @Mock
    private DbSourceService dbConnectionService;

    @InjectMocks
    private McpServerToolService toolService;

    private McpSession session;
    private String handlerReply = "{\"success\":true}";

    @BeforeEach
    void setUp() {
        lenient().when(toolPolicyService.forSurface(anyString())).thenReturn(ToolCallGate.ALLOW_ALL);
        lenient().when(settingService.universeIdOf(anyString())).thenReturn(UNIVERSE_ID);
        session = new McpSession("mcp-sess-1", McpSurface.ONE, USER, UNIVERSE_ID,
                System.currentTimeMillis());
        stubSurface();
    }

    @Test
    @DisplayName("fork 한 write 는 created:true 와 이름을, 이어지는 write 는 같은 이름과 created:false 를 싣는다")
    void firstWriteDisclosesCreatedBranchAndLaterWritesKeepTheName() {
        // Given — main pin session
        session.pinBranch(1944L, "main", true);
        when(branchContextService.forkBranchForUser(USER, UNIVERSE_ID))
                .thenReturn(new BranchContextService.EnsureResult(1945L, FORKED, true));
        lenient().when(slVersionService.findVersionById(1945L))
                .thenReturn(Optional.of(branch(1945L, FORKED)));

        // When
        JsonNode first = branchOf(toolService.callTool(session, "EditColumn", Map.of()));
        JsonNode second = branchOf(toolService.callTool(session, "EditTable", Map.of()));

        // Then
        assertThat(first.get("name").asText()).isEqualTo(FORKED);
        assertThat(first.get("versionId").asLong()).isEqualTo(1945L);
        assertThat(first.get("created").asBoolean()).isTrue();
        assertThat(first.get("note").asText()).contains("/mcp__quvi-data__branch");
        assertThat(second.get("name").asText()).isEqualTo(FORKED);
        assertThat(second.get("created").asBoolean()).isFalse();
        assertThat(second.has("note")).isFalse();
    }

    @Test
    @DisplayName("재접속으로 이어받은 branch 에 쓴 write 도 이름을 싣는다 — fork 가 없어도 사람은 이름을 모른다")
    void writeOnRestoredBranchDisclosesName() {
        session.pinBranch(1945L, FORKED, false);
        when(slVersionService.findVersionById(1945L)).thenReturn(Optional.of(branch(1945L, FORKED)));

        JsonNode branch = branchOf(toolService.callTool(session, "EditColumn", Map.of()));

        assertThat(branch.get("name").asText()).isEqualTo(FORKED);
        assertThat(branch.get("created").asBoolean()).isFalse();
    }

    @Test
    @DisplayName("main pin 의 첫 write 가 채널 포인터의 branch 를 이어받으면 fork 가 없으므로 created:false 다")
    void firstWriteThatTakesOverThePointersBranchIsNotCreated() {
        // Given — main pin 을 잡은 뒤 같은 계정의 다른 session 이 fork 해 채널 포인터에 남겼다
        session.pinBranch(1944L, "main", true);
        when(branchContextService.resolveMcpBranch(USER, UNIVERSE_ID))
                .thenReturn(new BranchContextService.BranchSnapshot(1945L, FORKED, false));

        JsonNode branch = branchOf(toolService.callTool(session, "EditColumn", Map.of()));

        assertThat(branch.get("name").asText()).isEqualTo(FORKED);
        assertThat(branch.get("versionId").asLong()).isEqualTo(1945L);
        assertThat(branch.get("created").asBoolean()).isFalse();
        assertThat(branch.has("note")).isFalse();
    }

    @Test
    @DisplayName("fork 직후 핸들러가 실패해도 오류 응답이 새 branch 를 알린다 — branch 는 이미 생겼다")
    void failedWriteAfterForkStillDisclosesBranch() {
        session.pinBranch(1944L, "main", true);
        when(branchContextService.forkBranchForUser(USER, UNIVERSE_ID))
                .thenReturn(new BranchContextService.EnsureResult(1945L, FORKED, true));
        handlerReply = "{\"success\":false,\"error\":\"INVALID_ARGUMENT\"}";

        JsonNode result = toolService.callTool(session, "EditColumn", Map.of());

        assertThat(result.get("isError").asBoolean()).isTrue();
        assertThat(branchOf(result).get("created").asBoolean()).isTrue();
    }

    @Test
    @DisplayName("main pin 에서 핸들러가 Branch 없이 그 자리에 쓴 write 는 fork 하지 않고 branch 를 싣지 않는다")
    void writeTheHandlerKeepsOffTheBranchStaysOnMainAndCarriesNoBranch() {
        // Given — 쓸 자리를 핸들러가 정하는 도구(자기 custom memory 편집)다. 이 핸들러는 Branch 를 청하지 않는다
        session.pinBranch(1944L, "main", true);

        JsonNode result = toolService.callTool(session, "EditContext", Map.of());

        assertThat(result.get("content").size()).isEqualTo(1);
        assertThat(session.isPinnedMain()).isTrue();
        assertThat(session.getPinnedVersionId()).isEqualTo(1944L);
    }

    @Test
    @DisplayName("read 응답에는 branch 를 싣지 않는다")
    void readCarriesNoBranch() {
        session.pinBranch(1944L, "main", true);

        JsonNode result = toolService.callTool(session, "GetContext", Map.of());

        assertThat(result.get("content").size()).isEqualTo(1);
    }

    @Test
    @DisplayName("사람의 답으로 쓴 결정이 main 에서 fork 하면 그 응답도 created:true 와 이름을 싣는다")
    void decisionThatForksDisclosesCreatedBranch() {
        session.pinBranch(1944L, "main", true);
        when(branchContextService.forkBranchForUser(USER, UNIVERSE_ID))
                .thenReturn(new BranchContextService.EnsureResult(1945L, FORKED, true));

        JsonNode branch = branchOf(toolService.decide(session, b -> {
            b.get();
            return McpToolSupport.toolResult(JsonMappers.DEFAULT, "{\"decision\":\"apply\"}", false);
        }));

        assertThat(branch.get("name").asText()).isEqualTo(FORKED);
        assertThat(branch.get("versionId").asLong()).isEqualTo(1945L);
        assertThat(branch.get("created").asBoolean()).isTrue();
        assertThat(branch.get("note").asText()).contains("/mcp__quvi-data__branch");
    }

    @Test
    @DisplayName("이미 Branch 에 있는 session 의 결정은 created:false 로, Branch 를 쓰지 않은 결정은 싣지 않는다")
    void decisionOnBranchIsNotCreatedAndNoWriteCarriesNoBranch() {
        session.pinBranch(1945L, FORKED, false);

        JsonNode branch = branchOf(toolService.decide(session, b -> {
            b.get();
            return McpToolSupport.toolResult(JsonMappers.DEFAULT, "{\"decision\":\"apply\"}", false);
        }));
        JsonNode untouched = toolService.decide(session,
                b -> McpToolSupport.toolResult(JsonMappers.DEFAULT, "{\"decision\":\"cancel\"}", false));

        assertThat(branch.get("name").asText()).isEqualTo(FORKED);
        assertThat(branch.get("created").asBoolean()).isFalse();
        assertThat(untouched.get("content").size()).isEqualTo(1);
    }

    @Test
    @DisplayName("Branch 를 잡고 다시 묻는 결정(input_required)은 그대로 돌려준다 — branch 는 답을 받아 쓴 응답에 실린다")
    void decisionThatAsksAgainIsReturnedAsItIs() {
        session.pinBranch(1945L, FORKED, false);

        JsonNode asked = toolService.decide(session, b -> {
            b.get();
            return JsonMappers.DEFAULT.createObjectNode().put("resultType", McpPersonDecision.RESULT_TYPE)
                    .put("requestState", "qd1.x");
        });

        assertThat(asked.path("resultType").asText()).isEqualTo(McpPersonDecision.RESULT_TYPE);
        assertThat(asked.has("content")).isFalse();
    }

    // ─── helpers ───

    private static JsonNode branchOf(JsonNode result) {
        JsonNode content = result.get("content");
        assertThat(content.size()).isEqualTo(2);
        try {
            return JsonMappers.DEFAULT.readTree(content.get(1).get("text").asText()).get("branch");
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private void stubSurface() {
        ToolHandler<ToolState> handler = new ToolHandler<>() {
            @Override
            public boolean canHandle(String toolName) {
                return true;
            }

            @Override
            public String execute(ToolState state, String toolName, Map<String, Object> arguments) {
                return handlerReply;
            }
        };
        ToolSurface<AgentState> surface =
                new ToolSurface<>(List.of(), new ToolDispatcher<>(List.of(handler), mock(AuditLogService.class), ToolCallGate.ALLOW_ALL));
        QuviRuntimeConfiguration config = QuviRuntimeConfiguration.builder().build();
        lenient().when(configProvider.buildToolSurfaceConfiguration(anyString(), any(), any()))
                .thenReturn(config);
        lenient().when(componentFactory.buildOneDoorToolSurface(eq(config), any())).thenReturn(surface);
    }

    private static LayerVersion branch(Long versionId, String name) {
        LayerVersion v = LayerVersion.builder()
                .branchName(name)
                .status(LayerVersionStatus.ACTIVE)
                .universeId(UNIVERSE_ID)
                .build();
        return LayerVersionFixtures.withId(versionId, v);
    }
}
