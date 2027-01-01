package com.daquv.quvi.agent.tool;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.dto.trace.TracePage;
import com.daquv.quvi.dto.trace.TraceWorkflowDto;
import com.daquv.quvi.service.trace.TraceReadService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;

/**
 * Purpose: property — 발화 목록의 한 행은 <b>좌표와 시각과 판정(상태·표식)</b>으로 고정이고, 질문
 *          원문은 200자에서 잘린다. 즉 응답 크기가 발화 본문에 비례하지 않는다.
 *
 * <p>정량 보증인 이유: 이 도구가 돌려주는 것은 전부 밖의 frontier model 이 보는 순간 air-gap 을 나간
 * 데이터다. 목록이 건수에 비례해 두꺼워지면 "좌표만 얻고 본문은 GetWorkflowTrace 로 내려간다"는 분업이
 * 무너지고, 노출 표면이 조회 건수만큼 커진다. 행의 키 집합을 통째로 못박아 두면 본문 필드가 나중에
 * 한 줄로 끼어들 때 여기서 걸린다.
 *
 * Rule: TR-C7, MSF-C4
 */
@ExtendWith(MockitoExtension.class)
class ListWorkflowsThinPayloadTest {

    private static final int QUESTION_CAP = 200;

    @Mock private TraceReadService traceReadService;

    private ListWorkflowsHandler handler;
    private AgentState state;

    @BeforeEach
    void setUp() {
        handler = new ListWorkflowsHandler(traceReadService);
        state = new AgentState();
        state.setUserId("operator");
    }

    @Test
    void aRowCarriesCoordinatesAndVerdictOnly_neverTheTurnBody() throws Exception {
        JsonNode row = firstRow(list("짧은 질문"));

        List<String> keys = new ArrayList<>();
        row.fieldNames().forEachRemaining(keys::add);
        assertThat(keys).containsExactlyInAnyOrder(
                "workflowId", "userId", "workflowType", "startedAt", "endedAt", "status",
                "signals", "question");
        assertThat(row.path("workflowId").asText()).isEqualTo("wf-1");
        assertThat(row.path("status").asText()).isEqualTo("error");
    }

    /** 표식은 고정 어휘 몇 글자다 — 행이 발화 크기에 비례해 두꺼워지는 축이 아니다. */
    @Test
    void theReviewSignalsRideAlongAsCodes_notProse() throws Exception {
        JsonNode row = firstRow(list("짧은 질문"));

        assertThat(row.path("signals")).hasSize(2);
        assertThat(row.path("signals").get(0).asText()).isEqualTo("no_data");
    }

    @Test
    void aLongQuestionIsTruncated_andSaysSo() throws Exception {
        JsonNode row = firstRow(list("가".repeat(QUESTION_CAP * 3)));

        assertThat(row.path("question").asText()).hasSize(QUESTION_CAP);
        assertThat(row.path("questionTruncated").asBoolean()).isTrue();
    }

    @Test
    void aShortQuestionIsNotMarkedTruncated() throws Exception {
        JsonNode row = firstRow(list("가".repeat(QUESTION_CAP)));

        assertThat(row.path("question").asText()).hasSize(QUESTION_CAP);
        assertThat(row.path("questionTruncated").isMissingNode()).isTrue();
    }

    /** 페이지가 잘려도 "몇 건인가" 는 답할 수 있어야 한다 — 그게 목록을 얇게 유지할 수 있는 이유다. */
    @Test
    void theMatchingTotalIsReportedSeparatelyFromThePage() throws Exception {
        JsonNode data = list("질문").path("data");

        assertThat(data.path("returnedCount").asInt()).isEqualTo(1);
        assertThat(data.path("totalElements").asLong()).isEqualTo(4321L);
    }

    private JsonNode list(String question) throws Exception {
        given(traceReadService.listWorkflowsForAgent(anyString(), any(), any(), anyInt(), anyInt()))
                .willReturn(TracePage.of(List.of(new TraceWorkflowDto(
                        "wf-1", "NL2SQL", "kim",
                        LocalDateTime.of(2026, 9, 16, 10, 0), LocalDateTime.of(2026, 9, 16, 10, 1),
                        "error", question, List.of("no_data", "retry:2"))), 0, 20, 4321L));

        JsonNode response = JsonMappers.DEFAULT.readTree(
                whenSuccess("listWorkflows", handler.execute(state, "listWorkflows", Map.of())));
        assertThat(response.path("success").asBoolean()).isTrue();
        return response;
    }

    private JsonNode firstRow(JsonNode response) {
        return response.path("data").path("workflows").get(0);
    }
}
