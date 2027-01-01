package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.service.inquirypurpose.InquiryPurposeGate;
import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.agent.common.tool.ToolDispatcher;
import com.daquv.quvi.service.tool.ToolHandler;
import com.daquv.quvi.agent.factory.ComponentFactory;
import com.daquv.quvi.agent.factory.ToolSurface;
import com.daquv.quvi.agent.tool.ExecuteSqlState;
import com.daquv.quvi.config.QuviRuntimeConfiguration;
import com.daquv.quvi.service.agent.QuviRuntimeConfigurationProvider;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-11-01 리뷰(#2659): 한 MCP session 에서 오래 도는 {@code ExecuteSql} 뒤의 직접 도구 호출이 끝없는
 * session lock 대기에 servlet 스레드를 붙잡았다. 앞 호출이 쥔 동안 온 호출은 정해진 만큼만 기다리고 다시 부르라는 실패로 끝난다.
 */
class McpDataSurfaceBusySessionTest {

    private static final String USER = "u1";

    private final McpSession session = new McpSession("s1", McpSurface.DATA, USER, 1L, System.currentTimeMillis());
    private McpDataPlaneService service;

    @BeforeEach
    void setUp() {
        ToolHandler<ExecuteSqlState> tool = new ToolHandler<>() {
            @Override
            public boolean canHandle(String toolName) {
                return true;
            }

            @Override
            public String execute(ExecuteSqlState state, String toolName, Map<String, Object> arguments) {
                return "{\"tables\":[]}";
            }
        };
        AuditLogService auditLogService = mock(AuditLogService.class);
        ComponentFactory factory = mock(ComponentFactory.class);
        when(factory.buildDataToolSurface(any(), any(), any())).thenReturn(new ToolSurface<>(List.of(),
                new ToolDispatcher<>(List.of(tool), auditLogService, ToolCallGate.ALLOW_ALL)));
        QuviRuntimeConfigurationProvider configProvider = mock(QuviRuntimeConfigurationProvider.class);
        when(configProvider.buildToolSurfaceConfiguration(anyString(), any(), any()))
                .thenReturn(QuviRuntimeConfiguration.builder().build());
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(USER)).thenReturn(null);
        ToolPolicyService policy = mock(ToolPolicyService.class);
        when(policy.forSurface(anyString())).thenReturn(ToolCallGate.ALLOW_ALL);
        service = new McpDataPlaneService(configProvider, factory, settings, null, policy, JsonMappers.DEFAULT, null, auditLogService, InquiryPurposeGate.OPEN);
        service.directLockWaitMs = 50;
    }

    @Test
    void aCallWhileAnotherHoldsTheSessionEndsAsARetryFailureAndTheNextCallRunsOnceItIsFree() throws Exception {
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        // 앞 호출 자리 — 회귀로 끝없이 기다리게 돼도 테스트가 멈추지 않게 몇 초 뒤엔 놓는다(그때 아래 단언이 깨진다).
        Thread runningQuery = new Thread(() -> {
            session.getLock().lock();
            try {
                held.countDown();
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                session.getLock().unlock();
            }
        });
        runningQuery.start();
        assertThat(held.await(5, TimeUnit.SECONDS)).isTrue();

        JsonNode busy = service.callTool(session, USER, "ListTables", Map.of(), true, USER);

        release.countDown();
        runningQuery.join();
        assertThat(busy.path("isError").asBoolean()).isTrue();
        assertThat(busy.path("content").path(0).path("text").asText()).contains("retry");

        JsonNode next = service.callTool(session, USER, "ListTables", Map.of(), true, USER);
        assertThat(next.path("isError").asBoolean()).isFalse();
    }
}
