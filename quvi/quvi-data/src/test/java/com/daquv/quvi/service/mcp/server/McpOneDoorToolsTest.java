package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — on the one door a tool name both halves offer is listed once, as the data tool, with the operator
 * tool's own arguments added; a call carrying such an argument is the operator tool's, and the operator tools nobody else
 * names follow the data tools.
 *
 * Rule: MSF-OD3
 */
class McpOneDoorToolsTest {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    private static JsonNode list(String json) throws Exception {
        return MAPPER.readTree(json);
    }

    @Test
    void aSharedNameIsTheDataTool_withTheOperatorOnlyArgumentsAdded() throws Exception {
        JsonNode data = list("{\"tools\":[{\"name\":\"ListTables\",\"description\":\"data\","
                + "\"inputSchema\":{\"type\":\"object\",\"properties\":{\"query\":{\"type\":\"string\"}}}},"
                + "{\"name\":\"ExecuteSql\",\"inputSchema\":{\"type\":\"object\"}}]}");
        JsonNode operator = list("{\"tools\":[{\"name\":\"listtables\",\"description\":\"operator\","
                + "\"inputSchema\":{\"type\":\"object\",\"properties\":{\"query\":{\"type\":\"integer\"},"
                + "\"area\":{\"type\":\"string\"}}}},"
                + "{\"name\":\"EditColumn\",\"inputSchema\":{\"type\":\"object\"}}]}");

        JsonNode merged = McpOneDoorTools.merge(data, operator).path("tools");

        assertThat(merged).extracting(t -> t.path("name").asText())
                .containsExactly("ListTables", "ExecuteSql", "EditColumn");
        JsonNode listTables = merged.get(0);
        assertThat(listTables.path("description").asText()).isEqualTo("data");
        assertThat(listTables.path("inputSchema").path("properties").path("query").path("type").asText())
                .as("the data tool's own argument keeps its definition").isEqualTo("string");
        assertThat(listTables.path("inputSchema").path("properties").has("area")).isTrue();
        assertThat(data.path("tools").get(0).path("inputSchema").path("properties").has("area"))
                .as("the data list it was given stays as it was").isFalse();
    }

    @Test
    void aPersonWithNoOperatorToolsGetsTheDataListAsItIs() throws Exception {
        JsonNode data = list("{\"tools\":[{\"name\":\"ExecuteSql\",\"inputSchema\":{\"type\":\"object\"}}]}");

        assertThat(McpOneDoorTools.merge(data, null)).isEqualTo(data);
    }

    @Test
    void aCallIsTheDataToolsOnlyWhileEveryArgumentIsOneTheDataToolDeclares() throws Exception {
        JsonNode data = list("{\"tools\":[{\"name\":\"ListTables\","
                + "\"inputSchema\":{\"type\":\"object\",\"properties\":{\"query\":{\"type\":\"string\"}}}}]}");

        assertThat(McpOneDoorTools.takesOnlyDataArguments(data, "listTables", Set.of("query"))).isTrue();
        assertThat(McpOneDoorTools.takesOnlyDataArguments(data, "ListTables", Set.of("query", "area"))).isFalse();
        assertThat(McpOneDoorTools.takesOnlyDataArguments(data, "NotListed", Set.of("area")))
                .as("a tool the data list does not hold is the data tool's to refuse").isTrue();
    }
}
