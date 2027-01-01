package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.service.inquirypurpose.InquiryPurposeGate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.audit.AuditActionKind;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 데이터 표면은 자기 tool 이름을 {@code catalog()} 처럼 대소문자를 가리지 않고 받는다. 철자만 다른 이름도
 * 모르는 tool 로 거절되지 않고, 그 도구로 가며, Tool Policy 는 상수의 이름으로 잰다. LLM 을 부르는 도구는 어느 철자로도
 * 모른다. 부른 쪽의 철자로 온 호출도 Audit Log 에는 상수의 이름으로 남아, 밖의 agent 의 조회가 막힌 것이라도
 * Read 로 보이고 걸리고 세어진다.
 *
 * Rule: AU-C5
 */
class McpDataToolNameCaseTest {

    private static final String USER = "u1";

    private final McpSession session = new McpSession("s1", McpSurface.DATA, USER, 1L, System.currentTimeMillis());
    private final List<String> policyNamesAsked = new ArrayList<>();
    private boolean allow = true;
    private McpDataPlaneService service;

    @BeforeEach
    void setUp() {
        ToolPolicyService policy = mock(ToolPolicyService.class);
        ToolCallGate gate = (user, tool) -> {
            policyNamesAsked.add(tool);
            return allow ? ToolCallGate.Decision.ALLOW : ToolCallGate.Decision.deny("denied", "policy");
        };
        when(policy.forSurface(anyString())).thenReturn(gate);
        service = new McpDataPlaneService(null, null, null, null, policy, JsonMappers.DEFAULT, null, mock(AuditLogService.class), InquiryPurposeGate.OPEN);
    }

    @Test
    void everyNameThisServiceAnswersIsKnownInAnyCase() {
        List<String> names = new ArrayList<>(McpDataPlaneService.catalogInOrder());
        names.removeAll(McpDataEndpointCatalog.names());
        names.removeAll(McpNotificationCatalog.names());
        names.removeAll(McpVocCatalog.names());

        assertThat(names).allSatisfy(name -> {
            assertThat(service.knows(name)).as(name).isTrue();
            assertThat(service.knows(name.toLowerCase(Locale.ROOT))).as(name).isTrue();
            assertThat(service.knows(name.toUpperCase(Locale.ROOT))).as(name).isTrue();
        });
        assertThat(service.knows("NoSuchTool")).isFalse();
        assertThat(service.knows("askdata")).isFalse();
    }

    @Test
    void everyNameThisServiceAnswersIsCanonicalInAnyCase() {
        List<String> names = new ArrayList<>(McpDataPlaneService.catalogInOrder());
        names.removeAll(McpDataEndpointCatalog.names());
        names.removeAll(McpNotificationCatalog.names());
        names.removeAll(McpVocCatalog.names());

        assertThat(names).allSatisfy(name -> {
            assertThat(McpDataPlaneService.canonicalName(name.toLowerCase(Locale.ROOT))).as(name).isEqualTo(name);
            assertThat(McpDataPlaneService.canonicalName(name.toUpperCase(Locale.ROOT))).as(name).isEqualTo(name);
        });
    }

    @Test
    void aLowerCaseExecuteSqlRefusedByTheInquiryPurposeGateIsRecordedAsARead() {
        AuditLogService audit = mock(AuditLogService.class);
        InquiryPurposeGate refusing = (user, attributes) -> {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "no inquiry purpose");
        };
        McpDataPlaneService gated = new McpDataPlaneService(null, null, null, null, mock(ToolPolicyService.class), JsonMappers.DEFAULT, null, audit, refusing);

        JsonNode result = gated.callTool(session, USER, "executesql", Map.of("sql", "select 1"), true, USER);

        assertThat(result.path("isError").asBoolean(false)).isTrue();
        ArgumentCaptor<String> action = ArgumentCaptor.forClass(String.class);
        verify(audit).recordAs(eq(USER), action.capture(), any(), eq(false), any(), any());
        assertThat(action.getValue()).isEqualTo("tool." + ToolName.EXECUTE_SQL.wire());
        assertThat(AuditActionKind.of(action.getValue(), null)).isEqualTo(AuditActionKind.READ);
    }

    @Test
    void aLowerCaseNameIsJudgedByTheConstantsPolicyName() {
        allow = false;

        JsonNode result = service.callTool(session, USER, "makedataresponse", Map.of("parts", List.of()), true, USER);

        assertThat(result.path("isError").asBoolean(false)).isTrue();
        assertThat(result.path("content").get(0).path("text").asText()).isEqualTo("denied");
        assertThat(policyNamesAsked).containsExactly(McpDataPlaneService.TOOL_MAKE_DATA_RESPONSE);
    }
}
