package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.agent.tool.ToolState;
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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — MCP 로 붙은 바깥 agent 의 조회 tool 호출은 Audit Log 에 남는다. 이 표면은 LLM node 없이
 * 세션 상태로 바로 돌아 Trace 도 대화 기록도 만들지 않는다 — "대화가 들고 있다" 는 근거가 서지 않으므로,
 * 여기 안 남으면 그 조회는 어디에도 없다. 문 하나의 operator tools 반쪽이다. 줄에는 그때 그 사람이 선 Universe 가 적힌다.
 *
 * Rule: AU-A1, AU-C3, AU-I9
 */
@ExtendWith(MockitoExtension.class)
class McpReadCallsAuditedTest {

    private static final Long UNIVERSE_ID = 901L;
    private static final String OPERATOR = "qv_demo";

    @Mock private QuviRuntimeConfigurationProvider configProvider;
    @Mock private ComponentFactory componentFactory;
    @Mock private BranchContextService branchContextService;
    @Mock private SlVersionService slVersionService;
    @Mock private AuditLogService auditLogService;

    @Mock
    private ToolPolicyService toolPolicyService;
    @Mock
    private SettingService settingService;

    // 호출마다 시작점의 DB 를 푼다 — 비어 있으면 시작점 없이 돈다
    @Mock
    private DbSourceService dbConnectionService;

    @InjectMocks
    private McpServerToolService toolService;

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
    void botSurfaceReadIsRecordedWithTheOperatorAndTheItem() {
        McpSession session = new McpSession("mcp-sess-1", McpSurface.ONE, OPERATOR, UNIVERSE_ID, System.currentTimeMillis());
        session.pinBranch(500L, "mcp-qv_demo-20260922-v0001", false);
        when(slVersionService.findVersionById(500L)).thenReturn(Optional.of(branch(500L)));
        ToolHandler<ToolState> ok = new ToolHandler<>() {
            @Override
            public boolean canHandle(String toolName) {
                return true;
            }

            @Override
            public String execute(ToolState state, String toolName, Map<String, Object> arguments) {
                return "{\"success\":true}";
            }
        };
        when(componentFactory.buildOneDoorToolSurface(eq(config), any())).thenReturn(
                new ToolSurface<>(List.of(), new ToolDispatcher<>(List.of(ok), auditLogService, ToolCallGate.ALLOW_ALL)));

        toolService.callTool(session, "GetTableSchema", Map.of("tables", List.of("ORDERS")));

        verify(auditLogService).recordAs(eq(OPERATOR), eq("tool.GetTableSchema"), eq("table ORDERS"), eq(true),
                any(), any(), eq(UNIVERSE_ID));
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
