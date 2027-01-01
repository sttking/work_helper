package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.agent.nl2sql.tool.GetTableSchemaHandler;
import com.daquv.quvi.config.QuviRuntimeConfiguration;
import com.daquv.quvi.service.mcp.server.McpDataAgentState;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — {@code ListTables} and {@code GetTableSchema} show each component's address beside its name where
 *          addresses are on, and where they are off the answer is exactly what it was without them. A component with no
 *          name has no address.
 *
 * Rule: MSF-DC6
 */
class ToolAnswersCarryComponentAddressesTest {

    private static final Long VERSION = 9L;
    private static final String MANIFEST = """
            {"semantic_tables":[{"name":"Orders","description":"Customer orders","columns":[
               {"name":"id","type":"bigint","description":"Order id"}]}],
             "expressions":[{"name":"big_orders","expr":"Orders.id > 100"},{"expr":"Orders.id IS NOT NULL"}],
             "join_graph":{"edges":[{"name":"orders_self","expr":"JOIN Orders o2 ON o2.id = Orders.id"}]}}
            """;

    private final SemanticService semantic = mock(SemanticService.class);
    private final QuviRuntimeConfiguration config = QuviRuntimeConfiguration.builder().userId("u1").build();

    private McpDataAgentState state() {
        when(semantic.findSemanticLayerJsonByVersionId(VERSION)).thenReturn(MANIFEST);
        McpDataAgentState state = new McpDataAgentState();
        state.setVersionId(VERSION);
        return state;
    }

    private String listTables(Long universe) throws Exception {
        return whenSuccess("ListTables", new ListTableHandler(new QueryReadContext(semantic, null, config, universe))
                .execute(state(), "ListTables", Map.of()));
    }

    private String schema(Long universe) throws Exception {
        return whenSuccess("GetTableSchema", new GetTableSchemaHandler(
                new QueryReadContext(semantic, null, config, universe))
                .execute(state(), "GetTableSchema", Map.of("tables", List.of("Orders"))));
    }

    @Test
    void offAnswersWhatTheAnswerWasBeforeAddresses() throws Exception {
        assertThat(listTables(null)).isEqualTo(listTables(null)).doesNotContain("uri");
        assertThat(schema(null)).doesNotContain("quvi-data://");
        QueryReadContext untouched = new QueryReadContext(semantic, null, config);
        assertThat(new ListTableHandler(untouched).execute(state(), "ListTables", Map.of())).isEqualTo(listTables(null));
        assertThat(new GetTableSchemaHandler(untouched).execute(state(), "GetTableSchema",
                Map.of("tables", List.of("Orders")))).isEqualTo(schema(null));
    }

    @Test
    void onAddsAUriToEachNamedComponentAndNothingElse() throws Exception {
        JsonNode tables = JsonMappers.DEFAULT.readTree(listTables(3L)).path("data").path("tables");
        assertThat(tables.path(0).path("uri").asText()).isEqualTo("quvi-data://3/tables/Orders");

        JsonNode schema = JsonMappers.DEFAULT.readTree(schema(3L));
        assertThat(schema.path("tables").path(0).path("uri").asText()).isEqualTo("quvi-data://3/tables/Orders");
        assertThat(schema.path("tables").path(0).path("columns").path(0).path("uri").asText())
                .isEqualTo("quvi-data://3/tables/Orders/columns/id");
        JsonNode expressions = schema.path("expressions");
        assertThat(expressions.path(0).path("uri").asText()).isEqualTo("quvi-data://3/expressions/big_orders");
        assertThat(expressions.path(1).has("uri")).isFalse();
        assertThat(schema.path("joins").path(0).path("uri").asText()).isEqualTo("quvi-data://3/joins/orders_self");
    }
}
