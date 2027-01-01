package com.daquv.quvi.agent.tool;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.entity.Generation;
import com.daquv.quvi.entity.Node;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.service.workspace.ReadBudget;
import com.daquv.quvi.service.sql.mask.SensitiveMasker;
import com.daquv.quvi.service.trace.TraceReadService;
import com.daquv.quvi.service.workflow.GenerationInput;
import com.daquv.quvi.service.workflow.GenerationView;
import com.daquv.quvi.service.workflow.WorkflowTraceReader;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.service.workspace.TokenEstimator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;

/**
 * Purpose: invariant — Trace 읽기 도구가 내는 LLM 입력·출력에는 그 turn 이 가린 값의 원본이 없다. 저장분은 모두에게 가림만
 *          거쳤고 이 도구는 바깥 agent(MCP)에게도 나가므로, 일반 사용자 판정의 값 집합으로 마저 가린다. 무엇을 가려야 할지
 *          모르는 turn 이면 본문을 내지 않는다.
 *
 * Rule: DM-O1
 */
@ExtendWith(MockitoExtension.class)
class GetWorkflowTraceMasksBodiesTest {

    private static final String WORKFLOW_ID = "wf-masked";
    private static final LocalDateTime T0 = LocalDateTime.of(2026, 11, 9, 9, 0);
    private static final String ORIGINAL = "홍길동";

    @Mock private WorkflowTraceReader workflowTraceReader;
    @Mock private TraceReadService traceReadService;

    private final AgentState state = new AgentState();

    @BeforeEach
    void setUp() {
        state.setUserId("operator");
        given(traceReadService.authorizeWorkflowForAgent(anyString(), anyString()))
                .willReturn(Workflow.builder().workflowId(WORKFLOW_ID).userId("u1")
                        .workflowType(WorkflowType.NL2SQL).workflowStart(T0)
                        .workflowStatus(WorkflowStatus.completed).build());
        Node node = Node.builder().nodeId("n1").nodeName("loop - step0").nodeStart(T0)
                .nodeStatus(Node.NodeStatus.completed)
                .generations(List.of(Generation.builder().id("g1").model("m").generationStart(T0).build()))
                .build();
        given(workflowTraceReader.nodesOf(WORKFLOW_ID)).willReturn(List.of(node));
        given(workflowTraceReader.viewOf("g1")).willReturn(new GenerationView(GenerationView.STRUCTURED,
                new GenerationInput("시스템 " + ORIGINAL, List.of(Map.of("role", "tool", "content",
                        "{\"rows\":[[\"" + ORIGINAL + "\"]]}")), List.of(), null, null),
                "{\"answer\":\"" + ORIGINAL + " 님\"}", null));
    }

    @Test
    void bodiesAreMaskedWithTheTurnsMaskedValues() throws Exception {
        given(workflowTraceReader.maskValuesForDisplay(WORKFLOW_ID, false)).willReturn(Map.of(ORIGINAL, "홍**"));

        String out = read();

        assertThat(out).doesNotContain(ORIGINAL).contains("홍**");
    }

    @Test
    void bodiesAreWithheldWhenTheTurnsMaskingIsUnknown() throws Exception {
        given(workflowTraceReader.maskValuesForDisplay(WORKFLOW_ID, false)).willReturn(null);

        String out = read();

        assertThat(out).doesNotContain(ORIGINAL).contains(SensitiveMasker.RESTORE_FAILED_MARKER);
    }

    private String read() throws Exception {
        GetWorkflowTraceHandler handler = new GetWorkflowTraceHandler(workflowTraceReader, traceReadService,
                new ReadBudget(1_000_000, TokenEstimator.fixed(1)));
        String json = whenSuccess("getWorkflowTrace", handler.execute(state, "getWorkflowTrace", Map.of("workflowId", WORKFLOW_ID,
                "parts", List.of("prompt", "output"),
                "prompt", Map.of("messages", "all", "include", List.of("systemPrompt")))));
        return JsonMappers.DEFAULT.readTree(json).toString();
    }
}
