package com.daquv.quvi.agent.tool;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.agent.common.tool.ToolDispatcher;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.dto.tool.ToolCall;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.sl.SemanticLayerService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — physical 이름으로 부른 Semantic Layer 편집 tool 의 Audit Log 줄도 대상은 그 이름이 풀린 semantic table·
 * semantic column 의 이름이라, 사람이 화면에서 고친 줄과 같은 대상 조각에 걸린다. agent 가 보낸 글자는 요청 요약에 남는다.
 * 풀리지 않는 이름은 보낸 글자 그대로 대상이 된다.
 *
 * Rule: AU-C6
 */
class AgentLineNamesTheSemanticItemNotThePhysicalNameTest {

    private static final Long VERSION_ID = 1L;
    private static final Long TABLE_ID = 200L;

    private final SemanticLayerService semanticLayerService = mock(SemanticLayerService.class);
    private final SemanticTableRepository tableRepository = mock(SemanticTableRepository.class);
    private final SemanticColumnRepository columnRepository = mock(SemanticColumnRepository.class);
    private final AuditLogService auditLogService = mock(AuditLogService.class);

    private ToolDispatcher<AgentState> dispatcher;

    @BeforeEach
    void setUp() {
        SemanticTable table = mock(SemanticTable.class);
        when(table.getTableId()).thenReturn(TABLE_ID);
        when(table.getVersionId()).thenReturn(VERSION_ID);
        when(table.getName()).thenReturn("Customer");
        when(table.getTableName()).thenReturn("CUST_BASE");
        when(table.getDescription()).thenReturn("d");
        when(tableRepository.findAllByVersionIdAndTableNameIgnoreCase(VERSION_ID, "CUST_BASE"))
                .thenReturn(List.of(table));

        SemanticColumn column = mock(SemanticColumn.class);
        when(column.getTableId()).thenReturn(TABLE_ID);
        when(column.getName()).thenReturn("customerName");
        when(column.getColumn()).thenReturn("CUST_NM");
        when(column.getVisibility()).thenReturn(ColumnVisibility.INCLUDED);
        when(columnRepository.findByVersionIdAndTableIdAndColumnIgnoreCase(VERSION_ID, TABLE_ID, "CUST_NM"))
                .thenReturn(Optional.of(column));

        dispatcher = new ToolDispatcher<>(List.of(
                new TableEditHandler(semanticLayerService, tableRepository, null),
                new ColumnDeleteHandler(semanticLayerService, tableRepository, columnRepository, null)),
                auditLogService, ToolCallGate.ALLOW_ALL);
    }

    @Test
    void aTableCalledByItsPhysicalNameIsNamedBySemanticTable() {
        dispatcher.executeTool(state(), call("EditTable", Map.of("tableName", "CUST_BASE", "description", "d")));

        Line line = line("tool.EditTable");
        assertThat(line.target()).isEqualTo("table Customer");
        assertThat(line.summary()).contains("tableName=CUST_BASE");
    }

    @Test
    void aColumnCalledByPhysicalNamesIsNamedBySemanticTableAndSemanticColumn() {
        dispatcher.executeTool(state(), call("DeleteColumn", Map.of("columnName", "CUST_BASE.CUST_NM")));

        Line line = line("tool.DeleteColumn");
        assertThat(line.target()).isEqualTo("column Customer.customerName");
        assertThat(line.summary()).contains("columnName=CUST_BASE.CUST_NM");
    }

    @Test
    void aNameThatDoesNotResolveStaysAsSent() {
        dispatcher.executeTool(state(), call("EditTable", Map.of("tableName", "NO_SUCH", "description", "d")));

        assertThat(line("tool.EditTable").target()).isEqualTo("table NO_SUCH");
    }

    private record Line(String target, String summary) {
    }

    private Line line(String action) {
        ArgumentCaptor<String> target = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> summary = ArgumentCaptor.forClass(String.class);
        verify(auditLogService).recordAs(eq("op-1"), eq(action), target.capture(), anyBoolean(), any(),
                summary.capture());
        return new Line(target.getValue(), summary.getValue());
    }

    private static AgentState state() {
        AgentState state = new AgentState();
        state.setWorkflowId("wf-1");
        state.setVersionId(VERSION_ID);
        state.agentContext().setActingUserId("op-1");
        return state;
    }

    private static ToolCall call(String name, Map<String, Object> arguments) {
        return ToolCall.builder().name(name).arguments(arguments).build();
    }
}
