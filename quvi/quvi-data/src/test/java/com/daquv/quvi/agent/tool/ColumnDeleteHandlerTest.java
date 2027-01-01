package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.dto.sl.CascadeDeletePreviewDto;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.fixture.TestConstants;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.service.sl.EvalCaseImpactService;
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
 * Purpose: invariant — agent 가 지우는 Semantic Column 은 DEPRECATED 뿐이고(다른 column 은 정본 경로를 부르기 전에 거절하며
 *          그 table 의 DEPRECATED column 을 알린다), 함께 지워지는 Expression·Join 이 있거나 Gold SQL 이 그 column 을 쓰는
 *          Eval Case 가 있으면 카드를 누른 사람만 지운다. 카드는 그 Eval Case 를 싣는다.
 *
 * Rule: SL-C18, MSF-C16, SL-I47
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ColumnDeleteHandlerTest {

    private static final Long VERSION_ID = 1L;
    private static final Long TABLE_ID = 200L;

    @Mock
    private SemanticLayerService semanticLayerService;
    @Mock
    private SemanticTableRepository tableRepository;
    @Mock
    private SemanticColumnRepository columnRepository;
    @Mock
    private EvalCaseImpactService evalCaseImpactService;

    private ColumnDeleteHandler handler;
    private AgentState agentState;

    @BeforeEach
    void setUp() {
        handler = new ColumnDeleteHandler(semanticLayerService, tableRepository, columnRepository,
                evalCaseImpactService);
        agentState = new AgentState();
        agentState.setWorkflowId(TestConstants.WORKFLOW_ID);
        agentState.setNodeId(TestConstants.NODE_ID);
        agentState.setUserId("user-1");
        agentState.setVersionId(VERSION_ID);

        SemanticTable table = mock(SemanticTable.class);
        when(table.getTableId()).thenReturn(TABLE_ID);
        when(table.getName()).thenReturn("Orders");
        when(tableRepository.findByVersionIdAndName(VERSION_ID, "Orders")).thenReturn(Optional.of(table));

        SemanticColumn amount = column(301L, "amount", ColumnVisibility.INCLUDED);
        SemanticColumn memo = column(302L, "memo", ColumnVisibility.DEPRECATED);
        when(columnRepository.findByVersionIdAndTableIdOrderByNameAsc(VERSION_ID, TABLE_ID))
                .thenReturn(List.of(amount, memo));
    }

    @Test
    void aColumnThatIsNotDeprecatedIsRejectedBeforeTheServiceIsCalled_namingTheDeprecatedOnes() throws Exception {
        String result = whenSuccess("DeleteColumn", handler.execute(agentState, "DeleteColumn", Map.of("columnName", "Orders.amount")));

        assertThat(result).contains(ToolResponse.PRECONDITION_NOT_MET).contains("Orders.amount is INCLUDED")
                .contains("SetColumnVisibility").contains("DEPRECATED columns of Orders: [memo]");
        verify(semanticLayerService, never()).deleteColumn(anyLong(), anyLong(), anyBoolean());
    }

    @Test
    void aDeprecatedColumnWithNothingToTakeAlongIsDeletedAtOnce() throws Exception {
        String result = whenSuccess("DeleteColumn", handler.execute(agentState, "DeleteColumn", Map.of("columnName", "Orders.memo")));

        assertThat(result).contains("\"success\":true").contains("Column deleted").contains("Orders.memo");
        verify(semanticLayerService).deleteColumn(VERSION_ID, 302L, false);
    }

    @Test
    void withDependents_onlyThePressDeletes() throws Exception {
        CascadeDeletePreviewDto preview = new CascadeDeletePreviewDto();
        preview.setHasDependencies(true);
        preview.setExpressions(List.of(new CascadeDeletePreviewDto.DependentEntity(7L, "memo_count", null)));
        when(semanticLayerService.deleteColumn(VERSION_ID, 302L, false)).thenReturn(preview);

        String byAgent = whenSuccess("DeleteColumn", handler.execute(agentState, "DeleteColumn",
                Map.of("columnName", "Orders.memo", "confirm", true)));

        assertThat(byAgent).contains("\"confirmRequired\":true").contains("memo_count")
                .contains("\"tool\":\"DeleteColumn\"").doesNotContain("Column deleted");
        verify(semanticLayerService, never()).deleteColumn(anyLong(), anyLong(), eq(true));

        agentState.setConfirmCardApply(true);
        String pressed = whenSuccess("DeleteColumn", handler.execute(agentState, "DeleteColumn",
                Map.of("columnName", "Orders.memo", "confirm", true)));

        assertThat(pressed).contains("Column deleted");
        verify(semanticLayerService).deleteColumn(VERSION_ID, 302L, true);
    }

    @Test
    void anEvalCaseWhoseGoldSqlUsesTheColumn_raisesACardCarryingIt_evenWithNothingToTakeAlong() throws Exception {
        when(evalCaseImpactService.ofColumn(VERSION_ID, 302L, "user-1"))
                .thenReturn(Optional.of(new EvalCaseImpactService.Impact(List.of("Orders.memo"), List.of(5))));
        when(semanticLayerService.previewColumnDeletion(VERSION_ID, 302L)).thenReturn(new CascadeDeletePreviewDto());

        String byAgent = whenSuccess("DeleteColumn", handler.execute(agentState, "DeleteColumn", Map.of("columnName", "Orders.memo")));

        assertThat(byAgent).contains("\"confirmRequired\":true").contains("\"evalCaseIds\":[5]")
                .doesNotContain("Column deleted");
        verify(semanticLayerService, never()).deleteColumn(anyLong(), anyLong(), anyBoolean());

        agentState.setConfirmCardApply(true);
        String pressed = whenSuccess("DeleteColumn", handler.execute(agentState, "DeleteColumn",
                Map.of("columnName", "Orders.memo", "confirm", true)));

        assertThat(pressed).contains("Column deleted").contains("\"evalCaseIds\":[5]");
        verify(semanticLayerService).deleteColumn(VERSION_ID, 302L, true);
    }

    private SemanticColumn column(Long columnId, String name, ColumnVisibility visibility) {
        SemanticColumn c = mock(SemanticColumn.class);
        when(c.getColumnId()).thenReturn(columnId);
        when(c.getTableId()).thenReturn(TABLE_ID);
        when(c.getName()).thenReturn(name);
        when(c.getColumn()).thenReturn(name);
        when(c.getVisibility()).thenReturn(visibility);
        when(columnRepository.findByVersionIdAndTableIdAndColumnIgnoreCase(VERSION_ID, TABLE_ID, name))
                .thenReturn(Optional.of(c));
        return c;
    }
}
