package com.daquv.quvi.service.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Function;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.agent.common.tool.ToolDispatcher;
import com.daquv.quvi.service.tool.ToolHandler;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.dto.tool.ToolCall;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.guardrail.GuardrailService;
import com.daquv.quvi.service.mcp.server.McpDataEndpointToolService;
import com.daquv.quvi.service.mcp.server.McpDataPlaneService;
import com.daquv.quvi.service.mcp.server.McpDataToolRouter;
import com.daquv.quvi.service.mcp.server.McpNotificationToolService;
import com.daquv.quvi.service.mcp.server.McpVocToolService;
import com.daquv.quvi.service.mcp.server.McpServer;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import com.daquv.quvi.service.universe.UniverseAssignmentService;
import com.daquv.quvi.service.universe.UniverseCrudService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.ThreadContextSnapshot;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — 요청이 없는 일(agent 의 도구 호출, Assignment Condition 이 한 이동)이 남긴 Audit Log 줄은 출처가 없다.
 * agent 풀이 그 turn 을 연 요청의 문맥을 옮겨 와도, 조건이 앞단의 요청 중에 옮겨도 그 요청의 접속 IP·채널·요청 ID·단말을 달지
 * 않는다. 밖의 agent 가 대화 없는 표면으로 보낸 호출은 그 요청 자체라 출처가 남는다. 사람이 누른 [Apply](확인 카드·Suggestion)가
 * 부른 도구 호출도 그 요청이 한 일이라 출처가 남는다.
 *
 * Rule: AU-C7
 */
class LinesWithNoRequestCarryNoOriginTest {

    private final AuditLogService auditLogService = mock(AuditLogService.class);

    private final List<AuditOrigin> origins = new ArrayList<>();

    @BeforeEach
    void setUp() {
        // 줄이 쓰이는 순간 그 줄이 받을 출처를 잡는다.
        doAnswer(i -> origins.add(AuditOrigin.current()))
                .when(auditLogService).recordAs(any(), anyString(), any(), anyBoolean(), any(), any());
        MockHttpServletRequest request = new MockHttpServletRequest("POST", McpServer.ENDPOINT_DATA);
        request.setRemoteAddr("10.0.0.5");
        request.addHeader("User-Agent", "Mozilla/5.0");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @AfterEach
    void leaveNoRequestBehind() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void aConversationsToolCallHasNoOrigin_evenWithTheTurnsRequestCarriedOver() {
        dispatcher().executeTool(state(), call());

        assertThat(origins).containsExactly(AuditOrigin.NONE);
        assertThat(AuditOrigin.current()).isNotEqualTo(AuditOrigin.NONE);
    }

    @Test
    void aCallOnASurfaceWithoutAConversationKeepsItsRequestsOrigin() {
        dispatcher().recordingReads().executeTool(state(), call());

        assertThat(origins).singleElement().satisfies(origin -> {
            assertThat(origin.clientIp()).isEqualTo("10.0.0.5");
            assertThat(origin.channel()).isEqualTo(AuditOrigin.CHANNEL_MCP);
        });
    }

    @Test
    void aToolCallAPersonsApplyMakesKeepsItsRequestsOrigin() {
        dispatcher().executeOnRequest(state(), call());

        assertThat(origins).singleElement().satisfies(origin -> {
            assertThat(origin.clientIp()).isEqualTo("10.0.0.5");
            assertThat(origin.requestId()).isNotNull();
            assertThat(origin.userAgent()).isEqualTo("Mozilla/5.0");
        });
    }

    @Test
    void aToolCallsWorkHandedToAnotherThreadStillHasNoOrigin() throws Exception {
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            ToolHandler<AgentState> handsOff = handler(() -> {
                ThreadContextSnapshot submitter = ThreadContextSnapshot.capture();
                CompletableFuture.runAsync(() -> {
                    try (ThreadContextSnapshot.Binding bound = submitter.bind()) {
                        auditLogService.recordAs("op-1", "tool.Fork", null, true, null, null);
                    }
                }, pool).join();
            });
            new ToolDispatcher<>(List.of(handsOff), auditLogService, ToolCallGate.ALLOW_ALL)
                    .executeTool(state(), ToolCall.builder().name("GetTableSchema").arguments(Map.of()).build());
        } finally {
            pool.shutdownNow();
        }

        assertThat(origins).containsExactly(AuditOrigin.NONE);
    }

    @Test
    void theOrchestratorsDataSurfaceCallHasNoOrigin_andAnOutsideClientsKeepsIt() {
        McpDataPlaneService dataPlane = mock(McpDataPlaneService.class);
        when(dataPlane.callTool(any(), any(), anyString(), any(), anyBoolean(), any()))
                .thenAnswer(i -> {
                    auditLogService.recordAs(i.getArgument(1), "tool." + i.getArgument(2), null, true, null, null);
                    return JsonMappers.DEFAULT.createObjectNode();
                });
        GuardrailService guardrail = mock(GuardrailService.class);
        when(guardrail.guard(any(), any(), any(), anyString(), any(), any())).thenAnswer(i -> {
            Function<Map<String, Object>, JsonNode> next = i.getArgument(5);
            return next.apply(i.getArgument(4));
        });
        McpDataToolRouter router = new McpDataToolRouter(dataPlane, mock(McpDataEndpointToolService.class),
                mock(McpNotificationToolService.class), mock(McpVocToolService.class), guardrail, auditLogService, mock(SettingService.class));

        router.call(null, "op-1", false, true, McpDataPlaneService.TOOL_LIST_TABLES, Map.of());
        router.call(null, "op-1", false, false, McpDataPlaneService.TOOL_LIST_TABLES, Map.of());

        assertThat(origins).hasSize(2);
        assertThat(origins.get(0)).isEqualTo(AuditOrigin.NONE);
        assertThat(origins.get(1).channel()).isEqualTo(AuditOrigin.CHANNEL_MCP);
    }

    @Test
    void anAssignmentConditionMoveDuringSomeonesRequestHasNoOrigin() {
        UniverseConfigRepository configs = mock(UniverseConfigRepository.class);
        when(configs.findByAssignmentConditionIsNotNull()).thenReturn(List.of(
                UniverseConfig.builder().universeId(12L).assignmentCondition("{{deptCd}} IN ('0301')").build()));
        UniverseRepository universes = mock(UniverseRepository.class);
        Universe target = mock(Universe.class);
        when(target.getUniverseId()).thenReturn(12L);
        when(universes.findAll()).thenReturn(List.of(target));
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf("user1")).thenReturn(11L);
        UniverseAssignmentService assignments = new UniverseAssignmentService(configs, universes,
                mock(UniverseCrudService.class), mock(UniverseScopeGuard.class), settings, auditLogService,
                mock(CheckpointVersionService.class));

        Long moved = assignments.reassign("user1", RequestAttributes.of(Map.of("deptCd", "0301")));

        assertThat(moved).isEqualTo(12L);
        assertThat(origins).containsExactly(AuditOrigin.NONE);
    }

    private ToolDispatcher<AgentState> dispatcher() {
        return new ToolDispatcher<>(List.of(handler(() -> { })), auditLogService, ToolCallGate.ALLOW_ALL);
    }

    private static ToolHandler<AgentState> handler(Runnable work) {
        return new ToolHandler<>() {
            @Override
            public boolean canHandle(String toolName) {
                return true;
            }

            @Override
            public String execute(AgentState state, String toolName, Map<String, Object> arguments) {
                work.run();
                return "{\"success\":true}";
            }

            @Override
            public boolean recordedElsewhere(String toolName, String response) {
                // 다른 스레드로 넘긴 일이 제 줄을 남긴 경우 — dispatcher 의 줄과 섞이지 않게.
                return "GetTableSchema".equals(toolName);
            }
        };
    }

    private static AgentState state() {
        AgentState state = new AgentState();
        state.setWorkflowId("wf-1");
        state.agentContext().setActingUserId("op-1");
        return state;
    }

    private static ToolCall call() {
        return ToolCall.builder().name("EditExpression").arguments(Map.of("name", "net")).build();
    }
}
