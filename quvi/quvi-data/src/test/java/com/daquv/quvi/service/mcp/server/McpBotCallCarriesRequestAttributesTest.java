package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.agent.tool.ToolState;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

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
import com.daquv.quvi.service.sql.access.RequestAttributeContext;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * Purpose: invariant — 운영자 MCP(문 하나의 operator tools 반쪽)의 tools/call 은 그 호출의 access token 이 실은 권한 속성을 agent state 에
 * 실어 도구에 건넨다. 도구는 요청 스레드가 아니라 state 에서 속성을 읽으므로(EditEval 는 채점 전에 state 의 값을
 * 스레드에 세운다), 안 실으면 속성이 있어야 열리는 {@code deny}·행 규칙이 "모름" 으로 떨어져 MCP 의 EditEval 가
 * 웹 console 과 다른 판정을 낸다.
 *
 * <p>같은 session 의 state 는 호출 사이에 산다 — 이전 호출의 속성이 다음 호출에 남지 않고, 속성 없이 온 호출은
 * 빈 속성으로 선다.
 *
 * Rule: MSF-IA4
 */
@ExtendWith(MockitoExtension.class)
class McpBotCallCarriesRequestAttributesTest {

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

    /** 핸들러가 실제로 본 state 의 속성 — 구멍의 관측점. */
    private final AtomicReference<RequestAttributes> seenByHandler = new AtomicReference<>();

    private QuviRuntimeConfiguration config;

    @BeforeEach
    void setUp() {
        lenient().when(toolPolicyService.forSurface(anyString())).thenReturn(ToolCallGate.ALLOW_ALL);
        lenient().when(settingService.universeIdOf(anyString())).thenReturn(UNIVERSE_ID);
        config = QuviRuntimeConfiguration.builder().build();
        lenient().when(configProvider.buildToolSurfaceConfiguration(anyString(), any(), any()))
                .thenReturn(config);
    }

    @AfterEach
    void clearThread() {
        RequestAttributeContext.clear();
    }

    @Test
    @DisplayName("요청 스레드에 선 권한 속성이 BOT 도구가 읽는 state 에 실린다")
    void requestThreadAttributesReachBotState() {
        McpSession session = pinnedBotSession();
        stubBotSurface();
        RequestAttributeContext.set(RequestAttributes.of(Map.of("dept", "A")));

        toolService.callTool(session, "ListContexts", Map.of("type", "memory"));

        assertThat(seenByHandler.get().values("dept")).containsExactly("A");
        assertThat(session.botState().agentContext().getRequestAttributes().values("dept")).containsExactly("A");
    }

    @Test
    @DisplayName("속성 없이 온 다음 호출은 앞 호출의 속성을 물려받지 않고 빈 속성으로 선다")
    void nextCallWithoutAttributesDoesNotInheritPreviousOnes() {
        McpSession session = pinnedBotSession();
        stubBotSurface();
        RequestAttributeContext.set(RequestAttributes.of(Map.of("dept", "A")));
        toolService.callTool(session, "ListContexts", Map.of("type", "memory"));

        RequestAttributeContext.clear();
        toolService.callTool(session, "ListContexts", Map.of("type", "memory"));

        assertThat(seenByHandler.get().isEmpty()).isTrue();
    }

    // ─── helpers ───

    private McpSession pinnedBotSession() {
        McpSession session = new McpSession("mcp-sess-1", McpSurface.ONE, OPERATOR, UNIVERSE_ID,
                System.currentTimeMillis());
        session.pinBranch(500L, "mcp-qv_demo-20260922-v0001", false);
        lenient().when(slVersionService.findVersionById(500L))
                .thenReturn(Optional.of(branch(500L)));
        return session;
    }

    private void stubBotSurface() {
        ToolHandler<ToolState> capturing = new ToolHandler<>() {
            @Override
            public boolean canHandle(String toolName) {
                return true;
            }

            @Override
            public String execute(ToolState state, String toolName, Map<String, Object> arguments) {
                seenByHandler.set(state.agentContext().getRequestAttributes());
                return "{\"success\":true}";
            }
        };
        lenient().when(componentFactory.buildOneDoorToolSurface(eq(config), any())).thenReturn(
                new ToolSurface<>(List.of(),
                        new ToolDispatcher<>(List.of(capturing), mock(AuditLogService.class), ToolCallGate.ALLOW_ALL)));
    }

    private static LayerVersion branch(Long versionId) {
        LayerVersion v = LayerVersion.builder()
                .branchName("mcp-qv_demo-20260922-v0001")
                .status(LayerVersionStatus.ACTIVE)
                .universeId(UNIVERSE_ID)
                .build();
        return LayerVersionFixtures.withId(versionId, v);
    }
}
