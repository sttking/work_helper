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
import com.daquv.quvi.agent.factory.ComponentFactory;
import com.daquv.quvi.agent.factory.ToolSurface;
import com.daquv.quvi.config.QuviRuntimeConfiguration;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.fixture.LayerVersionFixtures;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.agent.QuviRuntimeConfigurationProvider;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.branchcontext.BranchContextService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sql.write.WriteTrail;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * Purpose: invariant — 운영자 MCP(문 하나의 operator tools 반쪽)에서 ExecuteSql 이 사람에게 묻는 쓰기의 줄은 그 호출이 물을 길(client 의 form
 * elicitation)을 적는다. 같은 session 의 state 는 호출 사이에 살므로, 물을 길이 없는 다음 호출은 앞 호출의 길을 물려받지 않는다.
 *
 * Rule: AU-C9
 */
@ExtendWith(MockitoExtension.class)
class McpOperatorWriteLinesNameTheAskTest {

    private static final Long UNIVERSE_ID = 901L;
    private static final String OPERATOR = "user1";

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
    @Mock
    private DbSourceService dbConnectionService;

    @InjectMocks
    private McpServerToolService toolService;

    private final AtomicReference<WriteTrail> seenByHandler = new AtomicReference<>();

    @BeforeEach
    void setUp() {
        lenient().when(toolPolicyService.forSurface(anyString())).thenReturn(ToolCallGate.ALLOW_ALL);
        lenient().when(settingService.universeIdOf(anyString())).thenReturn(UNIVERSE_ID);
        QuviRuntimeConfiguration config = QuviRuntimeConfiguration.builder().build();
        lenient().when(configProvider.buildToolSurfaceConfiguration(anyString(), any(), any())).thenReturn(config);
        ToolHandler<ToolState> capturing = new ToolHandler<>() {
            @Override
            public boolean canHandle(String toolName) {
                return true;
            }

            @Override
            public String execute(ToolState state, String toolName, Map<String, Object> arguments) {
                seenByHandler.set(state.writeTrail());
                return "{\"success\":true}";
            }
        };
        lenient().when(componentFactory.buildOneDoorToolSurface(eq(config), any())).thenReturn(new ToolSurface<>(
                List.of(), new ToolDispatcher<>(List.of(capturing), mock(AuditLogService.class), ToolCallGate.ALLOW_ALL)));
    }

    @Test
    void aCallFromAClientThatElicitsFormsNamesFormElicitation() {
        McpSession session = pinnedBotSession();

        try (McpPersonReach.Scope ignored = McpPersonReach.open(McpPersonReach.FORM)) {
            toolService.callTool(session, "ExecuteSql", Map.of("sql", "DELETE FROM t"));
        }

        assertThat(seenByHandler.get().via()).isEqualTo(WriteTrail.VIA_FORM);
    }

    @Test
    void theNextCallWithNoOneToAskDoesNotInheritIt() {
        McpSession session = pinnedBotSession();
        try (McpPersonReach.Scope ignored = McpPersonReach.open(McpPersonReach.FORM)) {
            toolService.callTool(session, "ExecuteSql", Map.of("sql", "DELETE FROM t"));
        }

        toolService.callTool(session, "ExecuteSql", Map.of("sql", "DELETE FROM t"));

        assertThat(seenByHandler.get()).isEqualTo(WriteTrail.NONE);
    }

    private McpSession pinnedBotSession() {
        McpSession session = new McpSession("mcp-sess-1", McpSurface.ONE, OPERATOR, UNIVERSE_ID,
                System.currentTimeMillis());
        session.pinBranch(500L, "mcp-user1-20261213-v0001", false);
        LayerVersion branch = LayerVersion.builder()
                .branchName("mcp-user1-20261213-v0001")
                .status(LayerVersionStatus.ACTIVE)
                .universeId(UNIVERSE_ID)
                .build();
        lenient().when(slVersionService.findVersionById(500L))
                .thenReturn(Optional.of(LayerVersionFixtures.withId(500L, branch)));
        return session;
    }
}
