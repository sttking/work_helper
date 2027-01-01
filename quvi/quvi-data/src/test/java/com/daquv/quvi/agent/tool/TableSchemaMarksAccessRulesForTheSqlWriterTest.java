package com.daquv.quvi.agent.tool;

import com.daquv.quvi.agent.nl2sql.tool.GetTableSchemaHandler;
import com.daquv.quvi.config.QuviRuntimeConfiguration;
import com.daquv.quvi.service.mcp.server.McpDataAgentState;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.service.sql.access.AccessDisclosure;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — the agent that writes SQL learns before its first statement that Access Rules will enter it: the
 * table schema answer marks the table with each rule's type and the operator's description, never its expression. A rule
 * that changes nothing in this requester's SQL is not marked.
 *
 * Rule: AS-I9
 */
class TableSchemaMarksAccessRulesForTheSqlWriterTest {

    private static final Long VERSION = 7L;
    private static final String MANIFEST = "{\"semantic_tables\":[{\"name\":\"orders\",\"columns\":["
            + "{\"name\":\"amount\",\"type\":\"number\"},{\"name\":\"cost\",\"type\":\"number\"}],"
            + "\"access_rules\":["
            + "{\"type\":\"where\",\"enforcement\":\"mandatory\",\"expression\":\"region = {{region}}\","
            + "\"description\":\"Your region only\"},"
            + "{\"type\":\"column\",\"enforcement\":\"mandatory\",\"expression\":\"amount\"}]},"
            + "{\"name\":\"items\",\"columns\":[{\"name\":\"item_no\",\"type\":\"varchar\"}]}"
            + "],\"expressions\":[],\"join_graph\":{\"edges\":[]}}";

    @Test
    void aTableUnderRulesIsMarkedWithTypeAndDescriptionOnly() throws Exception {
        SemanticService semanticService = mock(SemanticService.class);
        when(semanticService.findSemanticLayerJsonByVersionId(VERSION)).thenReturn(MANIFEST);
        McpDataAgentState state = new McpDataAgentState();
        state.setVersionId(VERSION);

        String out = new GetTableSchemaHandler(new QueryReadContext(semanticService, mock(SqlServiceFactory.class),
                QuviRuntimeConfiguration.builder().userId("user1").build()))
                .execute(state, "GetTableSchema", Map.of("tables", List.of("orders", "items")));

        JsonNode tables = JsonMappers.DEFAULT.readTree(out).path("tables");
        assertThat(tables.get(0).path("accessRules")).isEqualTo(JsonMappers.DEFAULT.readTree(
                "[{\"type\":\"where\",\"description\":\"Your region only\"},{\"type\":\"column\"}]"));
        assertThat(tables.get(0).path("columns")).as("the rule narrowed the columns and is still told").hasSize(1);
        assertThat(tables.get(1).has("accessRules")).isFalse();
    }

    @Test
    void aRuleThatChangesNothingInThisRequestersSqlIsNotMarked() {
        Map<String, Object> table = Map.of("name", "orders", "access_rules", List.of(
                Map.of("type", "deny", "expression", "{{dept}} = 'A'"),
                Map.of("type", "column", "expression", "cost", "condition", "{{dept}} = 'A'")));

        assertThat(AccessDisclosure.ofTable(table, RequestAttributes.of(Map.of("dept", List.of("A"))))).isNull();
        assertThat(AccessDisclosure.ofTable(table, RequestAttributes.empty()))
                .containsExactly(Map.of("type", "column"));
    }
}
