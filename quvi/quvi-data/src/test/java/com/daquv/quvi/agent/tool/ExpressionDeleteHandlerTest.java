package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.dto.sl.CascadeDeletePreviewDto;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.fixture.TestConstants;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.service.sl.EvalCaseImpactService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-10-02 발견. 의존이 있는 expression 을 지우면 service 는 지우지 않고
 *          preview 를 돌려주는데 핸들러가 그것을 버리고 "deleted successfully" 로 답했다 — agent 가 지워지지 않은
 *          것을 지웠다고 보고했다. Gold SQL 이 닿는 Eval Case 가 있으면 함께 걷을 것이 없어도 카드가 서고, 카드와 응답은
 *          그 Eval Case 를 싣는다.
 *
 * Rule: SL-I43, SL-C18, MSF-C16
 */
@ExtendWith(MockitoExtension.class)
public class ExpressionDeleteHandlerTest {

    private static final Long WORKING_VERSION_ID = 1L;
    private static final Long EXPRESSION_ID = 100L;
    private static final String NAME = "총금액";
    private static final String EXPR = "/* 금액 합계 */ SUM(amount)";

    @Mock
    private SemanticLayerService semanticLayerService;

    @Mock
    private SemanticExpressionRepository expressionRepository;

    @Mock
    private EvalCaseImpactService evalCaseImpactService;

    private ExpressionDeleteHandler handler;
    private AgentState agentState;

    @BeforeEach
    public void setUp() {
        handler = new ExpressionDeleteHandler(semanticLayerService, expressionRepository, evalCaseImpactService);
        agentState = new AgentState();
        agentState.setWorkflowId(TestConstants.WORKFLOW_ID);
        agentState.setNodeId(TestConstants.NODE_ID);
        agentState.setUserId("user-1");
        agentState.setVersionId(WORKING_VERSION_ID);
    }

    @Test
    public void testExecute_missingName_ReturnsError() throws Exception {
        String result = whenSuccess("deleteExpression", handler.execute(agentState, "deleteExpression", Map.of()));

        assertThat(result).contains(ToolResponse.MISSING_ARGUMENT).contains("'name' is required");
    }

    @Test
    public void testExecute_unique_DeletesSuccessfully() throws Exception {
        stubExisting(NAME, EXPR);

        String result = whenSuccess("deleteExpression", handler.execute(agentState, "deleteExpression", Map.of("name", NAME)));

        assertThat(result).contains("\"success\":true");
        assertThat(result).contains("deleted successfully");
        verify(semanticLayerService).deleteExpression(anyLong(), eq(EXPRESSION_ID), eq(false));
    }

    @Test
    public void testExecute_notFound_ReturnsInvalidArgument() throws Exception {
        when(expressionRepository.findByVersionIdAndName(WORKING_VERSION_ID, "없는이름"))
                .thenReturn(Optional.empty());

        String result = whenSuccess("deleteExpression", handler.execute(agentState, "deleteExpression", Map.of("name", "없는이름")));

        assertThat(result).contains("\"success\":false");
        assertThat(result).contains(ToolResponse.INVALID_ARGUMENT);
        assertThat(result).contains("not found");
    }

    @Test
    public void testExecute_calledByAnotherExpression_isNotReportedAsDeleted_untilConfirmed() throws Exception {
        stubExisting(NAME, EXPR);
        CascadeDeletePreviewDto preview = new CascadeDeletePreviewDto();
        preview.setHasDependencies(true);
        preview.setExpressions(List.of(new CascadeDeletePreviewDto.DependentEntity(7L, "월별 매출 추이", null)));
        when(semanticLayerService.deleteExpression(anyLong(), eq(EXPRESSION_ID), eq(false))).thenReturn(preview);

        String first = whenSuccess("deleteExpression", handler.execute(agentState, "deleteExpression", Map.of("name", NAME)));

        assertThat(first).contains("\"confirmRequired\":true").contains("월별 매출 추이")
                .doesNotContain("deleted successfully");

        // agent 가 confirm 을 넘겨도 지우지 않는다 — 지우는 것은 카드를 누른 사람이다.
        String byAgent = whenSuccess("deleteExpression", handler.execute(agentState, "deleteExpression", Map.of("name", NAME, "confirm", true)));

        assertThat(byAgent).contains("\"confirmRequired\":true").doesNotContain("deleted successfully");

        agentState.setConfirmCardApply(true);
        String confirmed = whenSuccess("deleteExpression", handler.execute(agentState, "deleteExpression",
                Map.of("name", NAME, "confirm", true)));

        assertThat(confirmed).contains("deleted successfully");
    }

    @Test
    public void testExecute_citedWithoutCallers_previewListsKeptDescriptions_andNamesNoDeletion() throws Exception {
        stubExisting(NAME, EXPR);
        CascadeDeletePreviewDto preview = CascadeDeletePreviewDto.builder().hasDependencies(true)
                .expressions(List.of()).joins(List.of())
                .descriptions(List.of(new CascadeDeletePreviewDto.DependentEntity("EXPRESSION", 8L, "잔액", null)))
                .build();
        when(semanticLayerService.deleteExpression(anyLong(), eq(EXPRESSION_ID), eq(false))).thenReturn(preview);

        JsonNode data = JsonMappers.DEFAULT.readTree(
                whenSuccess("deleteExpression", handler.execute(agentState, "deleteExpression", Map.of("name", NAME)))).get("data");

        assertThat(data.get("applied").asBoolean()).isFalse();
        assertThat(data.get("confirmRequired").asBoolean()).isTrue();
        assertThat(data.get("impact").has("deleted")).isFalse();
        assertThat(data.at("/impact/kept/descriptions/0").asText()).isEqualTo("EXPRESSION 잔액");
        assertThat(data.get("message").asText()).doesNotContain("impact.deleted").contains("impact.kept");
        assertThat(data.at("/card/tool").asText()).isEqualTo("DeleteExpression");
        assertThat(data.at("/card/arguments/name").asText()).isEqualTo(NAME);
        assertThat(data.at("/card/arguments").has("confirm")).isFalse();
    }

    @Test
    public void testExecute_reachingEvalCases_raisesACardEvenWithNothingToTakeAlong_andCarriesThem() throws Exception {
        stubExisting(NAME, EXPR);
        SemanticExpression caller = SemanticExpression.builder().versionId(WORKING_VERSION_ID).name("월별 총금액")
                .expr("SUM(EXPRESSION('총금액')) / COUNT(month_cd)").build();
        when(semanticLayerService.expressionsDeletedWith(WORKING_VERSION_ID, NAME)).thenReturn(List.of(caller));
        // 함께 지워질 부르는 식의 본문까지 가려야 닿는 케이스를 다 잡는다.
        when(evalCaseImpactService.ofExpression(WORKING_VERSION_ID, List.of(EXPR, caller.getExpr()), "user-1"))
                .thenReturn(Optional.of(new EvalCaseImpactService.Impact(List.of("orders.amount"), List.of(3, 7))));
        when(semanticLayerService.previewExpressionDeletion(WORKING_VERSION_ID, EXPRESSION_ID))
                .thenReturn(CascadeDeletePreviewDto.builder().hasDependencies(true).expressions(List.of())
                        .joins(List.of()).descriptions(List.of()).build());

        JsonNode data = JsonMappers.DEFAULT.readTree(
                whenSuccess("deleteExpression", handler.execute(agentState, "deleteExpression", Map.of("name", NAME)))).get("data");

        assertThat(data.get("confirmRequired").asBoolean()).isTrue();
        assertThat(data.at("/affectedTests/evalCaseIds").toString()).isEqualTo("[3,7]");
        assertThat(data.get("message").asText()).contains("affectedTests").doesNotContain("impact.deleted");
        verify(semanticLayerService, never()).deleteExpression(anyLong(), anyLong(), anyBoolean());

        agentState.setConfirmCardApply(true);
        JsonNode pressed = JsonMappers.DEFAULT.readTree(whenSuccess("deleteExpression", handler.execute(agentState, "deleteExpression",
                Map.of("name", NAME, "confirm", true)))).get("data");

        assertThat(pressed.get("message").asText()).contains("deleted successfully");
        assertThat(pressed.at("/affectedTests/evalCaseIds").toString()).isEqualTo("[3,7]");
        verify(semanticLayerService).deleteExpression(WORKING_VERSION_ID, EXPRESSION_ID, true);
    }

    @Test
    public void testExecute_whenEvalCasesCannotBeTold_deletesAtOnce_withoutTheField() throws Exception {
        stubExisting(NAME, EXPR);
        when(evalCaseImpactService.ofExpression(anyLong(), any(), any())).thenReturn(Optional.empty());

        JsonNode data = JsonMappers.DEFAULT.readTree(
                whenSuccess("deleteExpression", handler.execute(agentState, "deleteExpression", Map.of("name", NAME)))).get("data");

        assertThat(data.get("message").asText()).contains("deleted successfully");
        assertThat(data.has("affectedTests")).isFalse();
    }

    // 사람 없이 연 turn(Conversation Trigger 의 turn, Question 의 답으로 고치는 run)에는 누를 사람이 없다 — 카드를 세우지
    // 않고, 모델에게 카드가 서 있다고 말하지 않는다.
    @ParameterizedTest
    @ValueSource(strings = {WorkflowType.BOT_TRIGGER, WorkflowType.SURVEY_ANSWER})
    public void testExecute_inATurnNobodyIsPresentFor_raisesNoCardAndSaysAPersonAppliesItOnTheScreen(String workflowType)
            throws Exception {
        agentState.setWorkflowType(workflowType);
        stubExisting(NAME, EXPR);
        CascadeDeletePreviewDto preview = new CascadeDeletePreviewDto();
        preview.setHasDependencies(true);
        preview.setExpressions(List.of(new CascadeDeletePreviewDto.DependentEntity(7L, "월별 매출 추이", null)));
        when(semanticLayerService.deleteExpression(anyLong(), eq(EXPRESSION_ID), eq(false))).thenReturn(preview);

        JsonNode data = JsonMappers.DEFAULT.readTree(
                whenSuccess("deleteExpression", handler.execute(agentState, "deleteExpression", Map.of("name", NAME)))).get("data");

        assertThat(data.get("applied").asBoolean()).isFalse();
        assertThat(data.get("confirmRequired").asBoolean()).isTrue();
        assertThat(data.hasNonNull("card")).isFalse();
        assertThat(data.get("message").asText()).doesNotContain("stands in front of the operator")
                .contains("no screen for the confirmation card");
    }

    private void stubExisting(String name, String expr) {
        SemanticExpression e = SemanticExpression.builder().versionId(WORKING_VERSION_ID).name(name).expr(expr).build();
        ReflectionTestUtils.setField(e, "expressionId", EXPRESSION_ID);
        when(expressionRepository.findByVersionIdAndName(WORKING_VERSION_ID, NAME)).thenReturn(Optional.of(e));
    }
}
