package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.service.inquirypurpose.InquiryPurposeGate;
import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.agent.common.tool.ToolCallGuard;
import com.daquv.quvi.agent.common.tool.ToolDispatcher;
import com.daquv.quvi.agent.common.tool.ToolResponseTuner;
import com.daquv.quvi.service.tool.ToolHandler;
import com.daquv.quvi.agent.factory.ComponentFactory;
import com.daquv.quvi.agent.factory.ToolSurface;
import com.daquv.quvi.agent.tool.ExecuteSqlState;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.config.QuviRuntimeConfiguration;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.agent.QuviRuntimeConfigurationProvider;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 데이터 표면의 직접 도구가 예상 못 한 예외로 끝나면 밖의 agent 에는 일반 문장과 오류 ID 만 가고, 예외의
 * 원문(DB driver·내부 주소)은 가지 않는다. 도구가 스스로 돌려준 실패(SQL 오류 등)는 agent 가 고칠 단서라 그대로 간다. 예상 못 한
 * 예외에 건 응답 규칙도 agent 에 닿고, 그때도 원문은 가지 않는다.
 *
 * Rule: CTX-C13
 */
class McpDataSurfaceDirectToolFailureTest {

    private static final String USER = "u1";
    private static final String RAW = "ORA-00942: table PAYROLL.SALARY does not exist at jdbc:oracle:thin:@10.0.0.7:1521";

    private final McpSession session = new McpSession("s1", McpSurface.DATA, USER, 1L, System.currentTimeMillis());
    private McpDataPlaneService service;
    private String handlerOutcome;
    private ToolResponseTuner tuner = ToolResponseTuner.NONE;

    @BeforeEach
    void setUp() {
        ToolHandler<ExecuteSqlState> tool = new ToolHandler<>() {
            @Override
            public boolean canHandle(String toolName) {
                return true;
            }

            @Override
            public String execute(ExecuteSqlState state, String toolName, Map<String, Object> arguments) {
                if (handlerOutcome != null) {
                    return handlerOutcome;
                }
                throw new IllegalStateException(RAW);
            }
        };
        AuditLogService auditLogService = mock(AuditLogService.class);
        ComponentFactory factory = mock(ComponentFactory.class);
        when(factory.buildDataToolSurface(any(), any(), any())).thenReturn(new ToolSurface<>(List.of(),
                new ToolDispatcher<>(List.of(tool), auditLogService, ToolCallGate.ALLOW_ALL, ToolCallGuard.NONE,
                        (versionId, name, response) -> tuner.tune(versionId, name, response))));
        QuviRuntimeConfigurationProvider configProvider = mock(QuviRuntimeConfigurationProvider.class);
        when(configProvider.buildToolSurfaceConfiguration(anyString(), any(), any()))
                .thenReturn(QuviRuntimeConfiguration.builder().build());
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(USER)).thenReturn(null);
        ToolPolicyService policy = mock(ToolPolicyService.class);
        when(policy.forSurface(anyString())).thenReturn(ToolCallGate.ALLOW_ALL);
        service = new McpDataPlaneService(configProvider, factory, settings, null, policy, JsonMappers.DEFAULT, null, auditLogService, InquiryPurposeGate.OPEN);
        MDC.put("requestId", "req-4242");
    }

    @AfterEach
    void tearDown() {
        MDC.remove("requestId");
    }

    @Test
    void anUnexpectedFailureReachesTheOutsideAgentAsTheFixedWordingWithTheErrorIdNotTheRawText() {
        JsonNode result = service.callTool(session, USER, "ExecuteSql", Map.of("sql", "select 1"), true, USER);

        String text = result.path("content").path(0).path("text").asText();
        assertThat(result.path("isError").asBoolean()).isTrue();
        assertThat(text).contains("req-4242").doesNotContain("ORA-00942").doesNotContain("PAYROLL")
                .doesNotContain("10.0.0.7");
    }

    @Test
    void aResponseRuleOnAnUnexpectedFailureReachesTheAgentWithoutTheRawText() {
        tuner = (versionId, name, response) -> response.replace("\"}}", " Try GetTableSchema first.\"}}");

        JsonNode result = service.callTool(session, USER, "ExecuteSql", Map.of("sql", "select 1"), true, USER);

        assertThat(result.path("isError").asBoolean()).isTrue();
        assertThat(result.path("content").path(0).path("text").asText())
                .contains("Try GetTableSchema first.").contains("req-4242").doesNotContain("ORA-00942");
    }

    @Test
    void aFailureTheToolReturnedItselfKeepsItsSentence() {
        handlerOutcome = ToolResponse.error(ToolResponse.SQL_EXECUTION_ERROR, "column X is not allowed");

        JsonNode result = service.callTool(session, USER, "ExecuteSql", Map.of("sql", "select 1"), true, USER);

        assertThat(result.path("isError").asBoolean()).isTrue();
        assertThat(result.path("content").path(0).path("text").asText()).contains("column X is not allowed");
    }
}
