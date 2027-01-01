package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.fixture.TestConstants;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.service.sl.EvalCaseImpactService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — `JoinDeleteHandler` 는 name 으로 대상을 찾는다 — UNIQUE delete / NONE not-found. Gold SQL 이 그 join 의
 *          table 들을 모두 딛는 Eval Case 가 있으면 지우지 않고 그 Eval Case 를 실은 카드를 세우고, 누른 사람만 지운다. 닿는
 *          케이스가 없으면 바로 지우며 빈 목록을 싣고, 가리지 못했으면 필드를 뺀다.
 *
 * Rule: SL-C18, MSF-C16
 */
@ExtendWith(MockitoExtension.class)
public class JoinDeleteHandlerTest {

    private static final Long WORKING_VERSION_ID = 1L;
    private static final Long JOIN_ID = 200L;
    private static final String NAME = "주문_상품";
    private static final String EXPR = "/* 주문 → 상품 */ LEFT JOIN products ON orders.product_id = products.id";

    @Mock
    private SemanticLayerService semanticLayerService;

    @Mock
    private SemanticJoinRepository joinRepository;

    @Mock
    private EvalCaseImpactService evalCaseImpactService;

    private JoinDeleteHandler handler;
    private AgentState agentState;

    @BeforeEach
    public void setUp() {
        handler = new JoinDeleteHandler(semanticLayerService, joinRepository, evalCaseImpactService);
        agentState = new AgentState();
        agentState.setWorkflowId(TestConstants.WORKFLOW_ID);
        agentState.setNodeId(TestConstants.NODE_ID);
        agentState.setUserId("user-1");
        agentState.setVersionId(WORKING_VERSION_ID);
    }

    @Test
    public void testExecute_missingName_ReturnsError() throws Exception {
        String result = whenSuccess("deleteJoin", handler.execute(agentState, "deleteJoin", Map.of()));

        assertThat(result).contains(ToolResponse.MISSING_ARGUMENT).contains("'name' is required");
    }

    @Test
    public void testExecute_unique_DeletesSuccessfully() throws Exception {
        stubExisting(EXPR);

        String result = whenSuccess("deleteJoin", handler.execute(agentState, "deleteJoin", Map.of("name", NAME)));

        assertThat(result).contains("\"success\":true");
        assertThat(result).contains("deleted successfully");
        verify(semanticLayerService).deleteJoin(anyLong(), eq(JOIN_ID));
    }

    @Test
    public void testExecute_notFound_ReturnsInvalidArgument() throws Exception {
        when(joinRepository.findByVersionIdAndName(WORKING_VERSION_ID, "없는이름")).thenReturn(Optional.empty());

        String result = whenSuccess("deleteJoin", handler.execute(agentState, "deleteJoin", Map.of("name", "없는이름")));

        assertThat(result).contains("\"success\":false");
        assertThat(result).contains(ToolResponse.INVALID_ARGUMENT);
        assertThat(result).contains("not found");
    }

    @Test
    public void reachingEvalCases_raiseACardCarryingThem_andOnlyThePressDeletes() throws Exception {
        stubExisting(EXPR);
        reaches(List.of(4, 12));

        JsonNode byAgent = data(whenSuccess("DeleteJoin", handler.execute(agentState, "DeleteJoin", Map.of("name", NAME, "confirm", true))));

        assertThat(byAgent.get("confirmRequired").asBoolean()).isTrue();
        assertThat(byAgent.at("/targets/0").asText()).isEqualTo(NAME);
        assertThat(byAgent.at("/affectedTests/evalCaseIds").toString()).isEqualTo("[4,12]");
        assertThat(byAgent.path("impact").has("deleted")).isFalse();
        assertThat(byAgent.at("/card/tool").asText()).isEqualTo("DeleteJoin");
        verify(semanticLayerService, never()).deleteJoin(anyLong(), anyLong());

        agentState.setConfirmCardApply(true);
        JsonNode pressed = data(whenSuccess("DeleteJoin", handler.execute(agentState, "DeleteJoin", Map.of("name", NAME, "confirm", true))));

        assertThat(pressed.get("message").asText()).contains("deleted successfully");
        assertThat(pressed.at("/affectedTests/evalCaseIds").toString()).isEqualTo("[4,12]");
        verify(semanticLayerService).deleteJoin(WORKING_VERSION_ID, JOIN_ID);
    }

    @Test
    public void noEvalCaseReached_deletesAtOnce_withAnEmptyList() throws Exception {
        stubExisting(EXPR);
        reaches(List.of());

        JsonNode data = data(whenSuccess("DeleteJoin", handler.execute(agentState, "DeleteJoin", Map.of("name", NAME))));

        assertThat(data.get("message").asText()).contains("deleted successfully");
        assertThat(data.at("/affectedTests/evalCaseIds").toString()).isEqualTo("[]");
    }

    @Test
    public void whenEvalCasesCannotBeTold_deletesAtOnce_withoutTheField() throws Exception {
        stubExisting(EXPR);
        when(evalCaseImpactService.ofJoin(WORKING_VERSION_ID, List.of(EXPR), "user-1")).thenReturn(Optional.empty());

        JsonNode data = data(whenSuccess("DeleteJoin", handler.execute(agentState, "DeleteJoin", Map.of("name", NAME))));

        assertThat(data.get("message").asText()).contains("deleted successfully");
        assertThat(data.has("affectedTests")).isFalse();
    }

    private void reaches(List<Integer> evalCaseIds) {
        when(evalCaseImpactService.ofJoin(WORKING_VERSION_ID, List.of(EXPR), "user-1"))
                .thenReturn(Optional.of(new EvalCaseImpactService.Impact(List.of("orders", "products"), evalCaseIds)));
    }

    private static JsonNode data(String response) throws Exception {
        return JsonMappers.DEFAULT.readTree(response).get("data");
    }

    private void stubExisting(String expr) {
        SemanticJoin join = SemanticJoin.builder().versionId(WORKING_VERSION_ID).name(NAME).expr(expr).build();
        ReflectionTestUtils.setField(join, "joinId", JOIN_ID);
        when(joinRepository.findByVersionIdAndName(WORKING_VERSION_ID, NAME)).thenReturn(Optional.of(join));
    }
}
