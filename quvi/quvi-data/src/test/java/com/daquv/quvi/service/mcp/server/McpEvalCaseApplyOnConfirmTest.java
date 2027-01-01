package com.daquv.quvi.service.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.agent.common.tool.ToolDispatcher;
import com.daquv.quvi.agent.factory.ComponentFactory;
import com.daquv.quvi.agent.factory.ToolSurface;
import com.daquv.quvi.agent.tool.ToolState;
import com.daquv.quvi.config.QuviRuntimeConfiguration;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.fixture.LayerVersionFixtures;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.agent.QuviRuntimeConfigurationProvider;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.branchcontext.BranchContextService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.service.tool.ToolHandler;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;

/**
 * Purpose: invariant — 운영자 MCP 표면의 Eval Case Suggest 도구가 큐 대신 확인 카드를 세우는 것은 그 호출의 client 가 사람에게
 * 물을 수 있고(form elicitation), 부른 사람이 Eval Case 변경을 반영할 수 있을 때뿐이다. 하나라도 아니면 지금처럼 큐다.
 * 어느 client 인지는 보지 않는다.
 *
 * Rule: MSF-C11
 */
@ExtendWith(MockitoExtension.class)
class McpEvalCaseApplyOnConfirmTest {

    private static final Long UNIVERSE_ID = 902L;
    private static final String OPERATOR = "qv_demo";

    @Mock private QuviRuntimeConfigurationProvider configProvider;
    @Mock private ComponentFactory componentFactory;
    @Mock private BranchContextService branchContextService;
    @Mock private SlVersionService slVersionService;
    @Mock private ToolPolicyService toolPolicyService;
    @Mock private SettingService settingService;
    @Mock private DbSourceService dbConnectionService;

    @InjectMocks
    private McpServerToolService toolService;

    private final AtomicReference<Boolean> seen = new AtomicReference<>();
    private QuviRuntimeConfiguration config;

    @BeforeEach
    void setUp() {
        lenient().when(toolPolicyService.forSurface(anyString())).thenReturn(ToolCallGate.ALLOW_ALL);
        lenient().when(settingService.universeIdOf(anyString())).thenReturn(UNIVERSE_ID);
        config = QuviRuntimeConfiguration.builder().build();
        lenient().when(configProvider.buildToolSurfaceConfiguration(anyString(), any(), any())).thenReturn(config);
        ToolHandler<ToolState> capturing = new ToolHandler<>() {
            @Override
            public boolean canHandle(String toolName) {
                return true;
            }

            @Override
            public String execute(ToolState state, String toolName, Map<String, Object> arguments) {
                seen.set(state.isEvalCaseApplyOnConfirm());
                return "{\"success\":true}";
            }
        };
        lenient().when(componentFactory.buildOneDoorToolSurface(eq(config), any())).thenReturn(new ToolSurface<>(List.of(),
                new ToolDispatcher<>(List.of(capturing), mock(AuditLogService.class), ToolCallGate.ALLOW_ALL)));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void onlyAClientThatCanAskAndAPersonWhoMayApplyTogetherRaiseTheCard() {
        assertThat(call(McpPersonReach.NONE, QuviRole.SL_EDITOR)).as("물을 수 없는 client").isFalse();
        assertThat(call(McpPersonReach.FORM, QuviRole.AUDITOR)).as("반영할 수 없는 사람").isFalse();
        assertThat(call(McpPersonReach.FORM, QuviRole.SL_EDITOR)).isTrue();
    }

    private boolean call(McpPersonReach reach, QuviRole role) {
        QuviUserDetails details = new QuviUserDetails(UserFixtures.createUser(OPERATOR), Set.of(role));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
        McpSession session = new McpSession("mcp-sess-tc", McpSurface.ONE, OPERATOR, UNIVERSE_ID,
                System.currentTimeMillis());
        session.pinBranch(500L, "mcp-qv_demo-20261217-v0001", false);
        LayerVersion branch = LayerVersionFixtures.withId(500L, LayerVersion.builder()
                .branchName("mcp-qv_demo-20261217-v0001").status(LayerVersionStatus.ACTIVE).universeId(UNIVERSE_ID)
                .build());
        lenient().when(slVersionService.findVersionById(500L)).thenReturn(Optional.of(branch));
        seen.set(null);
        try (McpPersonReach.Scope ignored = McpPersonReach.open(reach)) {
            toolService.callTool(session, "SuggestEditEvalCase", Map.of("evalCaseId", 1, "reason", "r"));
        }
        assertThat(seen.get()).as("the handler ran").isNotNull();
        return seen.get();
    }
}
