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
import com.daquv.quvi.fixture.LayerVersionFixtures;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.agent.QuviRuntimeConfigurationProvider;
import com.daquv.quvi.service.branchcontext.BranchContextService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sql.mask.AdminScreenGroup;
import com.daquv.quvi.service.sql.mask.MaskingExceptionsForTest;
import com.daquv.quvi.service.sql.mask.MaskingView;
import com.daquv.quvi.service.sql.mask.MaskingViewer;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.Isolated;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * Purpose: invariant — operator tools 는 어느 channel 에서 불려도 Console 묶음의 Masking Exception 을 받는다. MCP 로 부른
 * 도구에도 "가림" 예외가 걸려 운영자도 가린 값을 받고, 도구 결과는 영속 기록도 되므로 "원본" 예외는 역할의 기본 판정으로
 * 내려간다. 호출이 끝나면 요청 스레드에 묶음이 남지 않는다.
 *
 * Rule: DM-O13
 */
@ExtendWith(MockitoExtension.class)
@Isolated("Masking Exception 의 정적 연결을 바꾼다")
class McpBotCallTakesMaskingExceptionTest {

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

    /** 도구가 실행되는 순간의 판정 — SQL 결과를 내는 출구가 읽는 그 값. */
    private final AtomicReference<MaskingView> seenByTool = new AtomicReference<>();

    private QuviRuntimeConfiguration config;

    @BeforeEach
    void setUp() {
        lenient().when(toolPolicyService.forSurface(anyString())).thenReturn(ToolCallGate.ALLOW_ALL);
        lenient().when(settingService.universeIdOf(anyString())).thenReturn(UNIVERSE_ID);
        config = QuviRuntimeConfiguration.builder().build();
        lenient().when(configProvider.buildToolSurfaceConfiguration(anyString(), any(), any()))
                .thenReturn(config);
        UserFixtures.setAuthentication(UserFixtures.createUser(OPERATOR), UserFixtures.OPERATOR_ROLES);
    }

    @AfterEach
    void clearThread() {
        SecurityContextHolder.clearContext();
        MaskingViewer.set(null);
    }

    @Test
    void aMaskExceptionOnTheConsoleGroupMasksTheOperatorOverMcp() throws Exception {
        McpSession session = pinnedBotSession();
        stubBotSurface();

        try (AutoCloseable ignored = MaskingExceptionsForTest.use((group, userId, roles) ->
                group == AdminScreenGroup.CONSOLE ? MaskingView.CUSTOMER : MaskingView.defaultOf(true))) {
            toolService.callTool(session, "ListContexts", Map.of("type", "memory"));
        }

        assertThat(seenByTool.get()).isEqualTo(MaskingView.CUSTOMER);
        assertThat(MaskingViewer.currentScope()).as("요청 스레드에 남은 묶음").isNull();
    }

    @Test
    void aPassOriginalExceptionFallsBackToTheRoleDefault_becauseTheResultIsPersisted() throws Exception {
        McpSession session = pinnedBotSession();
        stubBotSurface();

        try (AutoCloseable ignored = MaskingExceptionsForTest.use((group, userId, roles) -> MaskingView.ORIGINAL)) {
            toolService.callTool(session, "ListContexts", Map.of("type", "memory"));
        }

        assertThat(seenByTool.get()).isEqualTo(MaskingView.OPERATOR);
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
                seenByTool.set(MaskingViewer.currentView());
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
