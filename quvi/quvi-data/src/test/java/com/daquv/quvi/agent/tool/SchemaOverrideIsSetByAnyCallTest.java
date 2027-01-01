package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.dto.sl.SlTableDto;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — EditTable sets a Semantic Table's schema and database override for any call, as the Semantic Layer
 * screen does: an empty value clears it back to the DB Source's default, a field not sent stays as it is, and a value
 * equal to the saved one saves nothing and echoes what is saved.
 */
@ExtendWith(MockitoExtension.class)
class SchemaOverrideIsSetByAnyCallTest {

    private static final Long BRANCH = 1L;
    private static final Long TABLE_ID = 200L;

    @Mock private SemanticLayerService service;
    @Mock private SemanticTableRepository tables;

    private TableEditHandler handler;
    private AgentState state;

    @BeforeEach
    void setUp() {
        handler = new TableEditHandler(service, tables, null);
        state = new AgentState();
        state.setUserId("user1");
        state.setVersionId(BRANCH);
        SemanticTable orders = mock(SemanticTable.class);
        lenient().when(orders.getTableId()).thenReturn(TABLE_ID);
        lenient().when(orders.getVersionId()).thenReturn(BRANCH);
        lenient().when(orders.getName()).thenReturn("Orders");
        lenient().when(orders.getDescription()).thenReturn("one row per order");
        lenient().when(orders.getDbName()).thenReturn("warehouse");
        lenient().when(orders.getSchemaName()).thenReturn("sales");
        lenient().when(orders.getTableName()).thenReturn("orders");
        lenient().when(tables.findByVersionIdAndName(BRANCH, "Orders")).thenReturn(Optional.of(orders));
    }

    @Test
    void theSchemaIsSetAndTheDatabaseKept() throws Exception {
        JsonNode result = run(Map.of("tableName", "Orders", "schemaName", " archive "));

        assertThat(result.path("success").asBoolean()).isTrue();
        assertThat(result.path("data").path("changes")).extracting(c -> c.path("field").asText() + ":"
                + c.path("before").asText() + "->" + c.path("after").asText()).containsExactly("schemaName:sales->archive");
        SlTableDto saved = saved();
        assertThat(saved.getSchemaName()).isEqualTo("archive");
        assertThat(saved.getDbName()).isEqualTo("warehouse");
        assertThat(saved.getDescription()).isEqualTo("one row per order");
    }

    @Test
    void anEmptyValueClearsTheOverride() throws Exception {
        JsonNode result = run(Map.of("tableName", "Orders", "schemaName", "", "dbName", "  "));

        assertThat(result.path("success").asBoolean()).isTrue();
        SlTableDto saved = saved();
        assertThat(saved.getSchemaName()).isEmpty();
        assertThat(saved.getDbName()).isEmpty();
    }

    @Test
    void anUnchangedValueSavesNothingAndEchoesWhatIsSaved() throws Exception {
        JsonNode result = run(Map.of("tableName", "Orders", "schemaName", "sales ", "dbName", "warehouse"));

        assertThat(result.path("error").path("code").asText()).isEqualTo(ToolResponse.NO_OP_EDIT);
        assertThat(result.path("error").path("message").asText())
                .contains("--- current schemaName ---\nsales").contains("--- current dbName ---\nwarehouse");
        verify(service, never()).updateTable(anyLong(), anyLong(), any(), anyBoolean());
    }

    private JsonNode run(Map<String, Object> args) throws Exception {
        return JsonMappers.DEFAULT.readTree(whenSuccess("EditTable", handler.execute(state, "EditTable", args)));
    }

    private SlTableDto saved() {
        ArgumentCaptor<SlTableDto> dto = ArgumentCaptor.forClass(SlTableDto.class);
        verify(service).updateTable(eq(BRANCH), eq(TABLE_ID), dto.capture(), eq(false));
        return dto.getValue();
    }
}
