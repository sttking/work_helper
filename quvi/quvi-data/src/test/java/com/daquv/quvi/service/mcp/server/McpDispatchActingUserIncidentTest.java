package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.agent.tool.ToolState;
import static org.mockito.ArgumentMatchers.eq;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.agent.common.tool.ToolDispatcher;
import com.daquv.quvi.service.tool.ToolHandler;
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
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-09-22 PoC(issue #1525). MCP 정방향 dispatch 가 session 의 검증된
 * operator 를 {@code userId} 로만 심고 {@code actingUserId} 는 비워 둬, 그것을 읽는 모든 것이 조용히
 * 죽었다. 증상 둘: (1) {@code ListContexts}/{@code GetContext}/{@code EditContext} 의
 * {@code type=memory}/{@code skill} 이 항상 빈 결과 — 콘솔에 universe 소유로 켜져 있는 항목까지
 * 탈락했다. (2) MCP 로 들어온 모든 쓰기 조작이 Audit Log에 {@code anonymous} 로 남았다.
 *
 * <p>여기서 잠그는 주장: <b>MCP session 의 신원은 두 축 모두에 앉는다</b> — 문 하나의 operator tools 반쪽이다.
 *
 * Rule: AU-I5, MC-A5
 */
@ExtendWith(MockitoExtension.class)
class McpDispatchActingUserIncidentTest {

    private static final Long UNIVERSE_ID = 901L;
    private static final String OPERATOR = "qv_demo";

    @Mock
    private QuviRuntimeConfigurationProvider configProvider;
    @Mock
    private ComponentFactory componentFactory;
    @Mock
    private BranchContextService branchContextService;
    @Mock
    private SlVersionService slVersionService;

    @Mock
    private ToolPolicyService toolPolicyService;
    @Mock
    private SettingService settingService;

    // 호출마다 시작점의 DB 를 푼다 — 비어 있으면 시작점 없이 돈다
    @Mock
    private DbSourceService dbConnectionService;

    @InjectMocks
    private McpServerToolService toolService;

    /** dispatch 된 핸들러가 실제로 본 actingUserId — 구멍의 관측점. */
    private final AtomicReference<String> dispatchedActingUser = new AtomicReference<>();
    private final AtomicReference<String> dispatchedUserId = new AtomicReference<>();

    private QuviRuntimeConfiguration config;

    @BeforeEach
    void setUp() {
        lenient().when(toolPolicyService.forSurface(anyString())).thenReturn(ToolCallGate.ALLOW_ALL);
        lenient().when(settingService.universeIdOf(anyString())).thenReturn(UNIVERSE_ID);
        config = QuviRuntimeConfiguration.builder().build();
        lenient().when(configProvider.buildToolSurfaceConfiguration(anyString(), any(), any()))
                .thenReturn(config);
    }

    @Test
    @DisplayName("BOT dispatch 는 session operator 를 actingUserId 로 심는다")
    void botDispatchPlantsActingUser() {
        // Given — branch 에 pin 된 정상 session
        McpSession session = botSession();
        session.pinBranch(500L, "mcp-qv_demo-20260922-v0001", false);
        when(slVersionService.findVersionById(500L))
                .thenReturn(Optional.of(branch(500L, LayerVersionStatus.ACTIVE)));
        stubBotSurface();

        // When — custom context를 읽는 tool
        toolService.callTool(session, "ListContexts", Map.of("type", "memory"));

        // Then — 두 축 모두
        assertThat(dispatchedActingUser.get()).isEqualTo(OPERATOR);
        assertThat(dispatchedUserId.get()).isEqualTo(OPERATOR);
    }

    // ─── helpers ───

    private McpSession botSession() {
        return new McpSession("mcp-sess-1", McpSurface.ONE, OPERATOR, UNIVERSE_ID, System.currentTimeMillis());
    }

    private void stubBotSurface() {
        ToolHandler<ToolState> capturing = new ToolHandler<>() {
            @Override
            public boolean canHandle(String toolName) {
                return true;
            }

            @Override
            public String execute(ToolState state, String toolName, Map<String, Object> arguments) {
                dispatchedActingUser.set(state.getActingUserId());
                dispatchedUserId.set(state.getUserId());
                return "{\"success\":true}";
            }
        };
        lenient().when(componentFactory.buildOneDoorToolSurface(eq(config), any())).thenReturn(
                new ToolSurface<>(List.of(), new ToolDispatcher<>(List.of(capturing), mock(AuditLogService.class), ToolCallGate.ALLOW_ALL)));
    }

    private static LayerVersion branch(Long versionId, LayerVersionStatus status) {
        LayerVersion v = LayerVersion.builder()
                .branchName("mcp-qv_demo-20260922-v0001")
                .status(status)
                .universeId(UNIVERSE_ID)
                .build();
        return LayerVersionFixtures.withId(versionId, v);
    }
}
