package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.dto.sl.CascadeDeletePreviewDto;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.fixture.TestConstants;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.service.sl.EvalCaseImpactService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — agent 는 Semantic Table 을 지울 수 있지만, 지우는 것은 늘 카드를 누른 사람이다: 함께 지워지는
 *          Expression·Join 이 없어도 agent 의 호출은 아무것도 지우지 않고 카드를 세우며, agent 가 confirm 을 넘겨도 마찬가지다.
 *          카드는 Gold SQL 이 그 table 을 쓰는 Eval Case 를 싣는다.
 *
 * Rule: SL-C18, MSF-C16
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TableDeleteHandlerTest {

    private static final Long VERSION_ID = 1L;
    private static final Long TABLE_ID = 200L;

    @Mock
    private SemanticLayerService semanticLayerService;
    @Mock
    private SemanticTableRepository tableRepository;
    @Mock
    private EvalCaseImpactService evalCaseImpactService;

    private TableDeleteHandler handler;
    private AgentState agentState;

    @BeforeEach
    void setUp() {
        handler = new TableDeleteHandler(semanticLayerService, tableRepository, evalCaseImpactService);
        agentState = new AgentState();
        agentState.setWorkflowId(TestConstants.WORKFLOW_ID);
        agentState.setNodeId(TestConstants.NODE_ID);
        agentState.setUserId("user-1");
        agentState.setVersionId(VERSION_ID);

        SemanticTable table = mock(SemanticTable.class);
        when(table.getTableId()).thenReturn(TABLE_ID);
        when(table.getName()).thenReturn("Orders");
        when(table.getTableName()).thenReturn("tb_orders");
        when(tableRepository.findByVersionIdAndName(VERSION_ID, "Orders")).thenReturn(Optional.of(table));
        when(tableRepository.findAllByVersionIdAndTableNameIgnoreCase(VERSION_ID, "tb_orders"))
                .thenReturn(List.of(table));
    }

    @Test
    void withNothingToTakeAlong_theAgentsCallStillDeletesNothing_andRaisesACard() throws Exception {
        when(semanticLayerService.previewTableDeletion(VERSION_ID, TABLE_ID)).thenReturn(emptyPreview());

        JsonNode data = JsonMappers.DEFAULT.readTree(
                whenSuccess("DeleteTable", handler.execute(agentState, "DeleteTable", Map.of("tableName", "tb_orders")))).get("data");

        assertThat(data.get("applied").asBoolean()).isFalse();
        assertThat(data.get("confirmRequired").asBoolean()).isTrue();
        assertThat(data.at("/targets/0").asText()).isEqualTo("Orders");
        assertThat(data.get("impact").has("deleted")).isFalse();
        assertThat(data.get("message").asText()).contains("All its columns").doesNotContain("impact.deleted");
        assertThat(data.at("/card/tool").asText()).isEqualTo("DeleteTable");
        assertThat(data.at("/card/arguments/tableName").asText()).isEqualTo("tb_orders");
        verify(semanticLayerService, never()).deleteTable(anyLong(), anyLong(), anyBoolean());
    }

    @Test
    void theCardCarriesTheEvalCasesWhoseGoldSqlUsesTheTable() throws Exception {
        when(semanticLayerService.previewTableDeletion(VERSION_ID, TABLE_ID)).thenReturn(emptyPreview());
        when(evalCaseImpactService.ofTable(VERSION_ID, TABLE_ID, "user-1"))
                .thenReturn(Optional.of(new EvalCaseImpactService.Impact(List.of("Orders"), List.of(2, 9))));

        JsonNode data = JsonMappers.DEFAULT.readTree(
                whenSuccess("DeleteTable", handler.execute(agentState, "DeleteTable", Map.of("tableName", "Orders")))).get("data");

        assertThat(data.at("/affectedTests/evalCaseIds").toString()).isEqualTo("[2,9]");
        assertThat(data.get("message").asText()).contains("affectedTests");
    }

    @Test
    void theAgentPassingConfirmDoesNotDelete_onlyThePressDoes() throws Exception {
        CascadeDeletePreviewDto preview = emptyPreview();
        preview.setJoins(List.of(new CascadeDeletePreviewDto.DependentEntity(7L, "orders_customers", null)));
        when(semanticLayerService.previewTableDeletion(VERSION_ID, TABLE_ID)).thenReturn(preview);

        String byAgent = whenSuccess("DeleteTable", handler.execute(agentState, "DeleteTable", Map.of("tableName", "Orders", "confirm", true)));

        assertThat(byAgent).contains("\"confirmRequired\":true").contains("orders_customers")
                .doesNotContain("Table deleted");
        verify(semanticLayerService, never()).deleteTable(anyLong(), anyLong(), anyBoolean());

        agentState.setConfirmCardApply(true);
        String pressed = whenSuccess("DeleteTable", handler.execute(agentState, "DeleteTable", Map.of("tableName", "Orders", "confirm", true)));

        assertThat(pressed).contains("\"success\":true").contains("Table deleted").contains("Orders");
        verify(semanticLayerService).deleteTable(VERSION_ID, TABLE_ID, true);
    }

    @Test
    void anUnknownTableIsRejected() throws Exception {
        String result = whenSuccess("DeleteTable", handler.execute(agentState, "DeleteTable", Map.of("tableName", "Nope")));

        assertThat(result).contains(ToolResponse.INVALID_ARGUMENT).contains("Table not found: Nope");
        verify(semanticLayerService, never()).deleteTable(anyLong(), eq(TABLE_ID), anyBoolean());
    }

    private static CascadeDeletePreviewDto emptyPreview() {
        return CascadeDeletePreviewDto.builder().hasDependencies(true)
                .expressions(List.of()).joins(List.of()).descriptions(List.of())
                .accessRules(List.of()).unanalyzed(List.of()).build();
    }
}
