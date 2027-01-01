package com.daquv.quvi.service.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.agent.common.tool.ToolDispatcher;
import com.daquv.quvi.agent.factory.ComponentFactory;
import com.daquv.quvi.agent.factory.ToolSurface;
import com.daquv.quvi.dto.tool.ToolDefinition;
import com.daquv.quvi.agent.tool.ExecuteSqlState;
import com.daquv.quvi.config.QuviRuntimeConfiguration;
import com.daquv.quvi.dto.inquirypurpose.InquiryPurposeOption;
import com.daquv.quvi.dto.inquirypurpose.InquiryPurposePolicy;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.agent.QuviRuntimeConfigurationProvider;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.inquirypurpose.InquiryPurposeGate;
import com.daquv.quvi.service.sql.access.RequestAttributeContext;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import com.daquv.quvi.service.tool.ToolHandler;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — 표준 MCP client 는 token 에 조회 목적을 못 실으므로 목적은 데이터 표면 도구의 {@code inquiryPurpose} 인자로 온다.
 * 조회 목적을 받는 Universe 에서만 도구 목록이 그 인자를 밝히고, 목적 없이 온 호출의 거절이 고를 수 있는 목록과 실을 방법을 싣는다.
 * 받지 않는 Universe 는 도구 목록도 거절도 달라지지 않는다. 인자는 입구가 읽는 Request Attribute 가 되고, 요청이 이미 같은 이름의 속성을
 * 실어 왔으면 그 값이 이긴다. 사람이 승인해 다시 온 쓰기도 첫 호출처럼 인자를 싣는다.
 *
 * Rule: IP-I4
 * Rule: IP-C3
 */
class InquiryPurposeRidesTheToolArgumentTest {

    private static final String USER = "person-1";
    private static final Map<String, Object> SQL = Map.of("sql", "SELECT 1");
    private static final InquiryPurposePolicy ON = new InquiryPurposePolicy(true, true, "inquiryPurpose",
            List.of(new InquiryPurposeOption("ANALYSIS", "Analysis", InquiryPurposeOption.Reason.NONE),
                    new InquiryPurposeOption("MARKETING", "Marketing", InquiryPurposeOption.Reason.REQUIRED)));

    private final McpSession session = new McpSession("s1", McpSurface.DATA, USER, 1L, System.currentTimeMillis());
    private final List<RequestAttributes> admitted = new ArrayList<>();
    private InquiryPurposePolicy policy;
    private McpDataPlaneService service;

    @BeforeEach
    void setUp() {
        policy = ON;
        ToolHandler<ExecuteSqlState> executeSql = new ToolHandler<>() {
            @Override
            public boolean canHandle(String toolName) {
                return true;
            }

            @Override
            public String execute(ExecuteSqlState state, String toolName, Map<String, Object> arguments) {
                return "{\"success\":true}";
            }
        };
        AuditLogService audit = mock(AuditLogService.class);
        ComponentFactory factory = mock(ComponentFactory.class);
        // AskData·GetResultPage 는 quvi-data 가 내지 않는다 — 목적 인자는 직접 쓰는 ExecuteSql 에 실린다.
        ToolDefinition executeSqlDefinition = ToolDefinition.builder().name("ExecuteSql").description("run a SELECT")
                .parameters(Map.of("type", "object", "properties", Map.of("sql", Map.of("type", "string")))).build();
        when(factory.buildDataToolSurface(any(), any(), any())).thenReturn(new ToolSurface<>(List.of(executeSqlDefinition),
                new ToolDispatcher<>(List.of(executeSql), audit, ToolCallGate.ALLOW_ALL)));
        QuviRuntimeConfigurationProvider configProvider = mock(QuviRuntimeConfigurationProvider.class);
        when(configProvider.buildToolSurfaceConfiguration(anyString(), any(), any()))
                .thenReturn(QuviRuntimeConfiguration.builder().build());
        SettingService settings = mock(SettingService.class);
        SlVersionService slVersions = mock(SlVersionService.class);
        when(slVersions.findMainVersionForUniverse(any())).thenReturn(Optional.empty());
        ToolPolicyService toolPolicy = mock(ToolPolicyService.class);
        when(toolPolicy.forSurface(anyString())).thenReturn(ToolCallGate.ALLOW_ALL);
        InquiryPurposeGate gate = new InquiryPurposeGate() {
            @Override
            public Long admit(String userId, RequestAttributes attributes) {
                return judge(attributes);
            }

            @Override
            public Long admitExecuteSql(String userId, RequestAttributes attributes, boolean recorded) {
                return judge(attributes);
            }

            @Override
            public InquiryPurposePolicy policyForUser(String userId) {
                return policy;
            }
        };
        McpDataResponseTool dataResponse = mock(McpDataResponseTool.class);
        when(dataResponse.definition()).thenReturn(JsonMappers.DEFAULT.createObjectNode().put("name", "MakeDataResponse"));
        service = new McpDataPlaneService(configProvider, factory, settings, slVersions, toolPolicy, JsonMappers.DEFAULT, dataResponse, audit, gate);
    }

    private Long judge(RequestAttributes attributes) {
        if (!policy.enabled()) {
            return null;
        }
        admitted.add(attributes);
        List<String> codes = attributes.values(policy.attributeName());
        if (codes == null || codes.size() != 1) {
            throw new BusinessException(ExceptionMessage.INQUIRY_PURPOSE_REQUIRED, "purpose needed");
        }
        return 1L;
    }

    @Test
    void aUniverseThatTakesPurposesDeclaresTheArgumentWithItsOptions() {
        JsonNode argument = argumentOf(service.listTools(session, USER), "ExecuteSql");

        assertThat(argument.path("properties").path("code").path("enum")).extracting(JsonNode::asText)
                .containsExactly("ANALYSIS", "MARKETING");
        assertThat(argument.path("required")).extracting(JsonNode::asText).containsExactly("code");
    }

    @Test
    void aUniverseThatDoesNotTakePurposesShowsNothingOfIt() {
        policy = InquiryPurposePolicy.off();

        assertThat(service.listTools(session, USER).toString()).doesNotContain("inquiryPurpose");
    }

    @Test
    void theArgumentArrivesAsTheRequestAttributeTheGateReads() {
        // 이 harness 는 실행 단계를 갖추지 않았다 — 입구가 본 속성과 그 호출 뒤의 자리만 본다.
        service.callTool(session, USER, "ExecuteSql", withPurpose("MARKETING", "campaign"), true, USER);

        RequestAttributes seen = admitted.get(0);
        assertThat(seen.values("inquiryPurpose")).containsExactly("MARKETING");
        assertThat(seen.values("inquiryPurposeReason")).containsExactly("campaign");
        // 그 호출 동안만 — 같은 스레드의 다음 일이 이 목적을 물려받지 않는다.
        assertThat(RequestAttributeContext.current().has("inquiryPurpose")).isFalse();
    }

    @Test
    void aCallWithoutItIsRefusedAndTheRefusalSaysWhatToSend() {
        JsonNode refused = service.callTool(session, USER, "ExecuteSql", SQL, true, USER);

        assertThat(refused.path("isError").asBoolean()).isTrue();
        assertThat(refused.path("content").path(0).path("text").asText()).contains("Ask the person")
                .contains("`MARKETING` (Marketing, needs a reason)").contains("`inquiryPurpose`");
        JsonNode hint = refused.path("structuredContent").path("inquiryPurpose");
        assertThat(refused.path("structuredContent").path("errorCode").asText())
                .isEqualTo(ExceptionMessage.INQUIRY_PURPOSE_REQUIRED.name());
        assertThat(hint.path("options")).hasSize(2);
        assertThat(hint.path("options").path(1).path("reason").asText()).isEqualTo("REQUIRED");
    }

    @Test
    void aRefusalOfAUniverseThatDoesNotTakePurposesNamesNone() {
        // 꺼진 설정에서도 입구가 거절하는 경우(가정) — 거절 문구는 목록을 지어내지 않는다.
        policy = InquiryPurposePolicy.off();
        InquiryPurposeGate refusing = new InquiryPurposeGate() {
            @Override
            public Long admit(String userId, RequestAttributes attributes) {
                throw new BusinessException(ExceptionMessage.INQUIRY_PURPOSE_REQUIRED, "purpose needed");
            }
        };
        McpDataPlaneService off = new McpDataPlaneService(null, null, mock(SettingService.class), null, mock(ToolPolicyService.class), JsonMappers.DEFAULT, null, mock(AuditLogService.class), refusing);

        JsonNode refused = off.callTool(session, USER, "ExecuteSql", SQL, true, USER);

        assertThat(refused.path("content").path(0).path("text").asText()).isEqualTo("purpose needed");
        assertThat(refused.path("structuredContent").has("inquiryPurpose")).isFalse();
    }

    @Test
    void anAttributeTheRequestAlreadyCarriesWinsOverTheArgument() {
        RequestAttributeContext.set(RequestAttributes.of(Map.of("inquiryPurpose", "ANALYSIS")));
        try {
            service.callTool(session, USER, "ExecuteSql", withPurpose("MARKETING", "campaign"), true, USER);
        } finally {
            RequestAttributeContext.clear();
        }

        assertThat(admitted.get(0).values("inquiryPurpose")).containsExactly("ANALYSIS");
        assertThat(admitted.get(0).has("inquiryPurposeReason")).isFalse();
    }

    @Test
    void anApprovedWriteCarriesTheArgumentToTheGateAndTheExecution() {
        McpDataPlaneService open = spy(service);
        doReturn(true).when(open).executeSqlOpenTo(USER);

        open.runApprovedWrite(session, USER, withPurpose("MARKETING", "campaign"));

        RequestAttributes executed = session.dataState().agentContext().getRequestAttributes();
        assertThat(List.of(admitted.get(0), executed)).allSatisfy(seen -> {
            assertThat(seen.values("inquiryPurpose")).containsExactly("MARKETING");
            assertThat(seen.values("inquiryPurposeReason")).containsExactly("campaign");
        });
        assertThat(RequestAttributeContext.current().has("inquiryPurpose")).isFalse();
    }

    @Test
    void anAttributeTheApprovedRequestAlreadyCarriesWinsOverTheArgument() {
        McpDataPlaneService open = spy(service);
        doReturn(true).when(open).executeSqlOpenTo(USER);
        RequestAttributeContext.set(RequestAttributes.of(Map.of("inquiryPurpose", "ANALYSIS")));
        try {
            open.runApprovedWrite(session, USER, withPurpose("MARKETING", "campaign"));
        } finally {
            RequestAttributeContext.clear();
        }

        assertThat(admitted.get(0).values("inquiryPurpose")).containsExactly("ANALYSIS");
    }

    @Test
    void theArgumentIsIgnoredWhereTheUniverseDoesNotTakePurposes() {
        policy = InquiryPurposePolicy.off();

        service.callTool(session, USER, "ExecuteSql", withPurpose("MARKETING", null), true, USER);

        assertThat(admitted).isEmpty();
    }

    private static Map<String, Object> withPurpose(String code, String reason) {
        Map<String, Object> purpose = new java.util.LinkedHashMap<>();
        purpose.put("code", code);
        if (reason != null) {
            purpose.put("reason", reason);
        }
        return Map.of("sql", "SELECT 1", "inquiryPurpose", purpose);
    }

    private static JsonNode argumentOf(JsonNode listed, String tool) {
        for (JsonNode t : listed.path("tools")) {
            if (tool.equals(t.path("name").asText())) {
                return t.path("inputSchema").path("properties").path("inquiryPurpose");
            }
        }
        return com.fasterxml.jackson.databind.node.MissingNode.getInstance();
    }
}
