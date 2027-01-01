package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.service.inquirypurpose.InquiryPurposeGate;
import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.agent.common.tool.ToolDispatcher;
import com.daquv.quvi.service.tool.ToolHandler;
import com.daquv.quvi.agent.factory.ComponentFactory;
import com.daquv.quvi.agent.factory.ToolSurface;
import com.daquv.quvi.agent.tool.ExecuteSqlState;
import com.daquv.quvi.config.QuviRuntimeConfiguration;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.service.agent.QuviRuntimeConfigurationProvider;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.util.JsonMappers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: property — 데이터 표면 session 하나의 {@code tools/list} 와 직접 도구 호출은 {@link McpDataPlaneService#BUILD_TTL_MS}
 * 안에서 runtime 설정과 직접 도구 표면을 한 번만 짓는다. 그 시간이 지나면 다시 지어 바뀐 main version 을 읽고, 다른 session 은
 * 따로 짓는다.
 */
class McpDataSurfaceBuildReuseTest {

    private static final String USER = "u1";
    private static final Long UNIVERSE = 1L;

    private final AtomicInteger configBuilds = new AtomicInteger();
    private final AtomicInteger surfaceBuilds = new AtomicInteger();
    private final AtomicLong now = new AtomicLong();
    private final List<Long> versionsSeen = new ArrayList<>();
    private Long mainVersion = 7L;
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
        when(factory.buildDataToolSurface(any(), any(), any())).thenAnswer(inv -> {
            surfaceBuilds.incrementAndGet();
            return new ToolSurface<>(List.of(),
                    new ToolDispatcher<>(List.of(tool), auditLogService, ToolCallGate.ALLOW_ALL));
        });
        QuviRuntimeConfigurationProvider configProvider = mock(QuviRuntimeConfigurationProvider.class);
        when(configProvider.buildToolSurfaceConfiguration(anyString(), any(), any())).thenAnswer(inv -> {
            configBuilds.incrementAndGet();
            return QuviRuntimeConfiguration.builder().build();
        });
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(USER)).thenReturn(UNIVERSE);
        SlVersionService versions = mock(SlVersionService.class);
        when(versions.findMainVersionForUniverse(UNIVERSE)).thenAnswer(inv -> {
            LayerVersion main = mock(LayerVersion.class);
            when(main.getVersionId()).thenReturn(mainVersion);
            return Optional.of(main);
        });
        ToolPolicyService policy = mock(ToolPolicyService.class);
        when(policy.forSurface(anyString())).thenReturn(ToolCallGate.ALLOW_ALL);
        McpDataResponseTool responseTool = mock(McpDataResponseTool.class);
        when(responseTool.definition()).thenReturn(
                JsonMappers.DEFAULT.createObjectNode().put("name", McpDataResponseTool.TOOL));
        service = new McpDataPlaneService(configProvider, factory, settings, versions, policy, JsonMappers.DEFAULT, responseTool, auditLogService, InquiryPurposeGate.OPEN);
        service.nanoClock = now::get;
    }

    private void call(McpSession session) {
        service.callTool(session, USER, "ExecuteSql", Map.of("sql", "select 1"), true, USER);
    }

    @Test
    void oneSessionAssemblesOnceAcrossItsToolCallsWithinTheTtl() {
        McpSession session = new McpSession("s1", McpSurface.DATA, USER, UNIVERSE, 0L);

        service.listTools(session, USER);
        call(session);
        call(session);
        call(session);

        assertThat(configBuilds).hasValue(1);
        assertThat(surfaceBuilds).hasValue(1);
        assertThat(versionsSeen).containsExactly(7L, 7L, 7L);
    }

    @Test
    void anotherSessionAssemblesItsOwn() {
        call(new McpSession("s1", McpSurface.DATA, USER, UNIVERSE, 0L));
        call(new McpSession("s2", McpSurface.DATA, USER, UNIVERSE, 0L));

        assertThat(configBuilds).hasValue(2);
    }

    @Test
    void pastTheTtlTheSessionAssemblesAgainAndReadsTheNewMainVersion() {
        McpSession session = new McpSession("s1", McpSurface.DATA, USER, UNIVERSE, 0L);
        call(session);

        mainVersion = 8L;
        now.addAndGet(TimeUnit.MILLISECONDS.toNanos(McpDataPlaneService.BUILD_TTL_MS));
        call(session);

        assertThat(configBuilds).hasValue(2);
        assertThat(surfaceBuilds).hasValue(2);
        assertThat(versionsSeen).containsExactly(7L, 8L);
    }
}
