package com.daquv.quvi.agent.tool;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.workspace.TokenEstimator;
import com.daquv.quvi.service.workspace.ReadBudget;
import com.daquv.quvi.service.trace.TraceReadService;
import com.daquv.quvi.service.workflow.WorkflowTraceReader;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.Map;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * Purpose: invariant — <b>발화를 열어도 되는지에 대한 판정은 하나다.</b> 목록과 상세가 같은 자리를
 *          타고, workflowId 를 안다는 사실만으로는 범위 밖 발화가 열리지 않는다.
 *
 * <p>이 도구가 내주는 것은 agent 가 본 prompt·messages·결과 전량이라 표면 중 가장 넓다. 목록에만
 * 범위를 걸고 상세를 열어 두면 좁은 문을 새로 만들고 넓은 문을 그대로 둔 꼴이 된다 — workflowId
 * 하나로 남의 Universe 발화가 통째로 읽힌다. 판독의 <i>표현</i>이 화면과 갈리는 것은 정상이지만
 * <i>판정</i>이 갈리면 안 된다.
 *
 * <p>거절이 본문 조회보다 <b>앞</b>이라는 것도 같이 잠근다 — 읽고 나서 버리면 이미 나간 것이다.
 *
 * Rule: TR-C8, MSF-C3
 */
@ExtendWith(MockitoExtension.class)
class GetWorkflowTraceScopeTest {

    private static final String WORKFLOW_ID = "wf-남의-universe";

    @Mock private WorkflowTraceReader workflowTraceReader;
    @Mock private TraceReadService traceReadService;

    private GetWorkflowTraceHandler handler;
    private AgentState state;

    @BeforeEach
    void setUp() {
        handler = new GetWorkflowTraceHandler(workflowTraceReader, traceReadService,
                new ReadBudget(1024, TokenEstimator.fixed(1)));
        state = new AgentState();
        state.setUserId("operator");
    }

    @Test
    void anOutOfScopeWorkflowIsRefused_beforeAnyOfItsBodyIsRead() throws Exception {
        willThrow(new BusinessException(ExceptionMessage.NOT_AUTHORIZED))
                .given(traceReadService).authorizeWorkflowForAgent(anyString(), anyString());

        JsonNode response = call();

        assertThat(response.path("success").asBoolean()).isFalse();
        assertThat(response.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        verifyNoInteractions(workflowTraceReader);
    }

    /** 없는 id 와 범위 밖 id 를 뭉치면 호출자가 오타를 고치다 시간을 버린다. */
    @Test
    void anUnknownWorkflowIsABadArgument_notAnAuthorizationAnswer() throws Exception {
        willThrow(new BusinessException(ExceptionMessage.NOT_FOUND))
                .given(traceReadService).authorizeWorkflowForAgent(anyString(), anyString());

        JsonNode response = call();

        assertThat(response.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
    }

    /** 목록에서 좌표만 들고 내려온 호출자가 "이게 누구 발화였더라" 로 되돌아가지 않게. */
    @Test
    void anAuthorizedTraceCarriesTheSameRowVocabularyAsTheList() throws Exception {
        given(traceReadService.authorizeWorkflowForAgent(anyString(), anyString()))
                .willReturn(Workflow.builder()
                        .workflowId(WORKFLOW_ID)
                        .userId("kim")
                        .workflowType("NL2SQL")
                        .workflowStart(LocalDateTime.of(2026, 9, 16, 10, 0))
                        .workflowEnd(LocalDateTime.of(2026, 9, 16, 10, 1))
                        .workflowStatus(WorkflowStatus.error)
                        .build());

        JsonNode data = call().path("data");

        assertThat(data.path("userId").asText()).isEqualTo("kim");
        assertThat(data.path("workflowType").asText()).isEqualTo("NL2SQL");
        assertThat(data.path("status").asText()).isEqualTo("error");
        assertThat(data.path("startedAt").asText()).startsWith("2026-09-16");
        assertThat(data.path("endedAt").asText()).startsWith("2026-09-16");
    }

    private JsonNode call() throws Exception {
        return JsonMappers.DEFAULT.readTree(whenSuccess("getWorkflowTrace", handler.execute(
                state, "getWorkflowTrace", Map.of("workflowId", WORKFLOW_ID))));
    }
}
