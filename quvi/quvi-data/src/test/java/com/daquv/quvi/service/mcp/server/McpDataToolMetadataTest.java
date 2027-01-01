package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — the data surface marks its tools by MCP's standard fields, so an agent that knows none of its tool
 * names behaves the same: a tool's hints say whether it writes (the seed's for the query agent's tools), the screen's
 * tools say the screen may call them, every argument that takes SQL says it is SQL, a mark a tool already carries is
 * kept, and a tool that declares an output schema returns its JSON as structured content that the schema admits.
 *
 * Rule: MSF-DC4
 */
class McpDataToolMetadataTest {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;
    private static final JsonSchemaFactory SCHEMAS = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012);

    private final McpDataToolMetadata metadata = new McpDataToolMetadata(
            Map.of("ExecuteSql", Map.of("readOnlyHint", false, "destructiveHint", true)));

    @Test
    void theListGetsHintsVisibilityAndSqlMarks_andKeepsWhatAToolAlreadyCarries() throws Exception {
        JsonNode listed = metadata.describe(MAPPER.readTree("""
                {"tools": [
                  {"name": "ExecuteSql", "inputSchema": {"type": "object", "properties": {"sql": {"type": "string"}}}},
                  {"name": "ListTables", "inputSchema": {"type": "object", "properties": {"query": {"type": "string"}}}},
                  {"name": "MakeDataResponse", "_meta": {"ui": {"resourceUri": "ui://x"}},
                   "inputSchema": {"type": "object", "properties": {"tables": {"type": "array",
                     "items": {"type": "object", "properties": {"sql": {"type": "string"}}}}}}},
                  {"name": "ShapedSql", "annotations": {"readOnlyHint": true}, "_meta": {"ui": {"visibility": ["app"]}},
                   "inputSchema": {"type": "object", "properties": {"sql": {"type": ["string", "null"]}}}},
                  {"name": "remote_tool", "inputSchema": {"type": "object", "properties": {"sql": {"type": "integer"}}}}
                ]}"""));
        JsonNode execute = listed.path("tools").get(0);
        JsonNode listTables = listed.path("tools").get(1);
        JsonNode card = listed.path("tools").get(2);
        JsonNode screen = listed.path("tools").get(3);
        JsonNode other = listed.path("tools").get(4);

        assertThat(execute.path("annotations").path("destructiveHint").asBoolean()).isTrue();
        assertThat(execute.path("inputSchema").path("properties").path("sql").path("contentMediaType").asText())
                .isEqualTo("application/sql");
        assertThat(execute.path("_meta").path("ui").path("visibility")).extracting(JsonNode::asText)
                .containsExactly("model", "app");
        assertThat(listTables.path("annotations").path("readOnlyHint").asBoolean()).isTrue();
        assertThat(card.path("_meta").path("ui").path("resourceUri").asText()).isEqualTo("ui://x");
        assertThat(card.path("inputSchema").path("properties").path("tables").path("items").path("properties")
                .path("sql").path("contentMediaType").asText()).isEqualTo("application/sql");
        assertThat(card.has("outputSchema")).isTrue();
        assertThat(screen.path("_meta").path("ui").path("visibility")).extracting(JsonNode::asText)
                .containsExactly("app");
        assertThat(screen.path("inputSchema").path("properties").path("sql").path("contentMediaType").asText())
                .isEqualTo("application/sql");
        assertThat(other.path("inputSchema").path("properties").path("sql").has("contentMediaType"))
                .as("only text can be SQL").isFalse();
        assertThat(other.has("annotations")).isFalse();
    }

    @Test
    void aResultAsTheSurfaceWritesItBecomesStructuredContentThatPassesItsSchema() throws Exception {
        JsonNode result = McpToolSupport.toolResult(MAPPER,
                "{\"endpoints\":[{\"endpointId\":\"ep-1\",\"sql\":\"SELECT 1\"}],\"max\":5}", false);

        JsonNode attached = McpDataToolMetadata.attach(McpDataEndpointCatalog.TOOL_LIST_ENDPOINTS, result);

        JsonNode structured = attached.get("structuredContent");
        assertThat(structured.path("endpoints").size()).isEqualTo(1);
        assertThat(SCHEMAS.getSchema(McpDataToolMetadata.outputSchema(McpDataEndpointCatalog.TOOL_LIST_ENDPOINTS))
                .validate(structured)).isEmpty();
        assertThat(attached.get("content")).isEqualTo(result.get("content"));
    }

    @Test
    void aFailureAndAToolWithoutASchemaAreLeftAsTheyAre() {
        JsonNode failed = McpToolSupport.toolResult(MAPPER, "{\"x\":1}", true);
        JsonNode undeclared = McpToolSupport.toolResult(MAPPER, "{\"x\":1}", false);

        assertThat(McpDataToolMetadata.attach(McpDataEndpointCatalog.TOOL_LIST_ENDPOINTS, failed)).isEqualTo(failed);
        assertThat(McpDataToolMetadata.attach("ListTables", undeclared)).isEqualTo(undeclared);
    }
}
