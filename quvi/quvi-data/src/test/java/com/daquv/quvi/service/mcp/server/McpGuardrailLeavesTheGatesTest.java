package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.service.inquirypurpose.InquiryPurposeGate;
import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.agent.common.tool.ToolDispatcher;
import com.daquv.quvi.service.tool.ToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.factory.ComponentFactory;
import com.daquv.quvi.agent.factory.ToolSurface;
import com.daquv.quvi.agent.tool.ExecuteSqlState;
import com.daquv.quvi.config.QuviRuntimeConfiguration;
import com.daquv.quvi.repository.GuardrailEventRepository;
import com.daquv.quvi.service.agent.QuviRuntimeConfigurationProvider;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.guardrail.GuardrailPolicyService;
import com.daquv.quvi.service.guardrail.GuardrailPolicyService.Document;
import com.daquv.quvi.service.guardrail.GuardrailPolicyService.Mode;
import com.daquv.quvi.service.guardrail.GuardrailRule;
import com.daquv.quvi.service.guardrail.GuardrailScope;
import com.daquv.quvi.service.guardrail.GuardrailService;
import com.daquv.quvi.service.sql.SqlReadOnlyGuard;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Guardrail 이 통과시키거나 가린 호출도 Tool Policy 와 읽기 전용 판정은 Guardrail 이 없을 때와 똑같이
 * 판정한다. Enforce 의 Mask 가 인자를 새 map 으로 바꿔 넘겨도, 막힌 사람의 호출은 Tool Policy 에서 막히고, 가린 뒤에도 조회가
 * 아닌 문장은 읽기 전용 판정에서 막혀 DB 에 닿지 않는다.
 *
 * Rule: GR-I4
 */
class McpGuardrailLeavesTheGatesTest {

    private static final String USER = "u1";
    private static final String RRN = "900101-1234567";
    private static final String EXECUTE_SQL = ToolName.EXECUTE_SQL.wire();

    private final GuardrailPolicyService guardrailPolicy = mock(GuardrailPolicyService.class);
    private final GuardrailEventRepository guardrailEvents = mock(GuardrailEventRepository.class);
    private final ToolPolicyService toolPolicy = mock(ToolPolicyService.class);
    private final List<String> judged = new ArrayList<>();
    private final List<String> sentToDatabase = new ArrayList<>();
    private McpDataToolRouter router;

    @BeforeEach
    void setUp() {
        // ExecuteSql 의 sql 에 걸린 주민번호를 가려 넘기는 Enforce 규칙 — 이 호출은 Guardrail 을 지나되 인자가 바뀐다.
        when(guardrailPolicy.current(null)).thenReturn(new Document(Mode.ENFORCE, Map.of("mask-sql-pii",
                new GuardrailRule(GuardrailRule.Direction.INBOUND, GuardrailRule.Detector.PII, GuardrailRule.Action.MASK,
                        true, List.of(EXECUTE_SQL), List.of("sql"), null, null, List.of(), null,
                        List.of()))));
        GuardrailScope scope = mock(GuardrailScope.class);
        when(scope.universeOfActor(any())).thenReturn(null);
        AuditLogService audit = mock(AuditLogService.class);
        GuardrailService guardrail = new GuardrailService(guardrailPolicy, scope, guardrailEvents, audit,
                JsonMappers.DEFAULT);

        // ExecuteSql 이 서는 자리 — 받은 문장에 제품의 읽기 전용 판정을 대고, 지난 것만 DB 로 보낸다.
        ToolHandler<ExecuteSqlState> executeSql = new ToolHandler<>() {
            @Override
            public boolean canHandle(String toolName) {
                return ToolName.EXECUTE_SQL.matches(toolName);
            }

            @Override
            public String execute(ExecuteSqlState state, String toolName, Map<String, Object> arguments) {
                String sql = (String) arguments.get("sql");
                judged.add(sql);
                SqlReadOnlyGuard.Verdict verdict = SqlReadOnlyGuard.check(new SqlAnalysisService(null, "postgres"), sql);
                if (!verdict.passed()) {
                    return ToolResponse.error(ToolResponse.SQL_EXECUTION_ERROR, verdict.reason());
                }
                sentToDatabase.add(sql);
                return "{\"success\":true}";
            }
        };
        // Tool Policy 의 관문은 데이터 표면이 넘긴 그대로 dispatcher 에 선다 — 대역이 바꾸면 이 테스트가 잠그는 자리가 사라진다.
        ComponentFactory factory = mock(ComponentFactory.class);
        when(factory.buildDataToolSurface(any(), any(), any())).thenAnswer(inv -> new ToolSurface<>(List.of(),
                new ToolDispatcher<>(List.of(executeSql), audit, inv.getArgument(2))));
        QuviRuntimeConfigurationProvider configProvider = mock(QuviRuntimeConfigurationProvider.class);
        when(configProvider.buildToolSurfaceConfiguration(anyString(), any(), any()))
                .thenReturn(QuviRuntimeConfiguration.builder().build());
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(USER)).thenReturn(null);
        McpDataPlaneService dataPlane = new McpDataPlaneService(configProvider, factory, settings, null, toolPolicy, JsonMappers.DEFAULT, null, audit, InquiryPurposeGate.OPEN);

        router = new McpDataToolRouter(dataPlane, null, null, null, guardrail, audit, settings);
    }

    @Test
    void aCallTheGuardrailMaskedIsStillRefusedByToolPolicy() {
        when(toolPolicy.forSurface(anyString()))
                .thenReturn((user, tool) -> ToolCallGate.Decision.deny("ExecuteSql is not allowed for you", "tool policy"));

        JsonNode result = call("SELECT balance FROM account WHERE rrn = '" + RRN + "'");

        assertThat(result.path("isError").asBoolean()).isTrue();
        assertThat(text(result)).contains("ExecuteSql is not allowed for you");
        assertThat(judged).isEmpty();
        assertThat(sentToDatabase).isEmpty();
    }

    @Test
    void aNonSelectThatSurvivesMaskingIsStillRefusedByTheReadOnlyCheck() {
        when(toolPolicy.forSurface(anyString())).thenReturn(ToolCallGate.ALLOW_ALL);

        JsonNode result = call("DELETE FROM account WHERE rrn = '" + RRN + "'");

        // 판정은 Guardrail 이 가린 뒤의 문장을 받았다 — 원문이 아니라 실제로 넘어간 인자가 판정받는다.
        assertThat(judged).singleElement().satisfies(sql -> assertThat(sql).contains("[masked:RRN]").doesNotContain(RRN));
        assertThat(result.path("isError").asBoolean()).isTrue();
        assertThat(text(result)).contains("Only read-only queries are allowed");
        assertThat(sentToDatabase).isEmpty();
    }

    private JsonNode call(String sql) {
        McpSession session = new McpSession("s1", McpSurface.DATA, USER, null, System.currentTimeMillis());
        return router.call(session, USER, false, false, EXECUTE_SQL, Map.of("sql", sql));
    }

    private static String text(JsonNode result) {
        return result.path("content").path(0).path("text").asText();
    }
}
