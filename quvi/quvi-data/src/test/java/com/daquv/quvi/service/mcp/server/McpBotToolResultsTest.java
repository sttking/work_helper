package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — a tool that declares an output schema returns its own JSON as
 *          {@code structuredContent} beside the unchanged text, wherever that JSON sits among the content items (a
 *          notice before it, the Branch disclosure after it). A failure, a result that is still asking the person, an
 *          external server's tool and a tool without a schema are returned as they were. The list gains hints and
 *          schemas only on the tools that declare them. A tool that asks a person publishes, besides its own result,
 *          the card it returns when the client cannot ask and the result after the person decided; an answer that is
 *          only text (the person did not decide) is carried as that result.
 *
 * Rule: MSF-C10
 */
class McpBotToolResultsTest {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;
    private static final String SCHEMA = "{\"type\":\"object\",\"properties\":{\"success\":{\"const\":true}}}";

    private final McpBotToolResults results = new McpBotToolResults(
            Map.of("ListSuggestions", Map.of("readOnlyHint", true, "openWorldHint", false),
                    "EditTable", Map.of("readOnlyHint", false, "destructiveHint", true)),
            Map.of("ListSuggestions", SCHEMA, "EditColumnLabel", SCHEMA), Set.of("EditColumnLabel"));

    @Test
    void theToolsJsonBecomesStructuredContent_andTheTextStaysAsItWas() throws Exception {
        String raw = "{\"success\":true,\"data\":{\"tables\":[],\"count\":0}}";
        JsonNode call = McpToolSupport.toolResult(MAPPER, raw, false);

        JsonNode out = results.attach("listsuggestions", call);

        assertThat(out.get("structuredContent")).isEqualTo(MAPPER.readTree(raw));
        assertThat(out.get("content")).isEqualTo(call.get("content"));
        assertThat(out.get("isError")).isEqualTo(call.get("isError"));
    }

    @Test
    void theToolsJsonIsTheFirstJsonItem_notTheNoticeBeforeIt_northeBranchAfterIt() throws Exception {
        String raw = "{\"success\":true,\"data\":{\"count\":1}}";
        ObjectNode call = (ObjectNode) McpToolSupport.toolResult(MAPPER, raw, false);
        call.withArray("content").insertObject(0).put("type", "text").put("text", "The pinned Branch was merged.");
        call.withArray("content").addObject().put("type", "text").put("text", "{\"branch\":{\"name\":\"b\"}}");

        JsonNode out = results.attach("ListSuggestions", call);

        assertThat(out.get("structuredContent")).isEqualTo(MAPPER.readTree(raw));
    }

    @Test
    void failuresAndUndeclaredToolsAndAskingResultsAreUntouched() {
        JsonNode failed = McpToolSupport.toolResult(MAPPER,
                "{\"success\":false,\"error\":{\"code\":\"INVALID_ARGUMENT\",\"message\":\"m\"}}", true);
        JsonNode undeclared = McpToolSupport.toolResult(MAPPER, "{\"success\":true,\"data\":{}}", false);
        ObjectNode asking = MAPPER.createObjectNode().put("resultType", "input_required");

        assertThat(results.attach("ListSuggestions", failed)).isSameAs(failed);
        assertThat(results.attach("EditTable", undeclared)).isSameAs(undeclared);
        assertThat(results.attach("remote__search", undeclared)).isSameAs(undeclared);
        assertThat(results.attach("ListSuggestions", asking)).isSameAs(asking);
    }

    @Test
    void aToolThatAsksAPerson_publishesItsOwnResultTheCardAndTheDecidedResult() throws Exception {
        JsonNode published = results.outputSchema("EditColumnLabel");

        assertThat(published.path("anyOf")).hasSize(3);
        assertThat(published.path("anyOf").get(0)).isEqualTo(MAPPER.readTree(SCHEMA));
        assertThat(results.outputSchema("ListSuggestions")).isEqualTo(MAPPER.readTree(SCHEMA));
    }

    @Test
    void aDecidedResultIsItsJson_andAnAnswerThatIsOnlyTextBecomesItsResult() throws Exception {
        String decided = "{\"decidedBy\":\"user1\",\"decision\":\"apply\",\"result\":{\"rows\":[]}}";
        ObjectNode notDecided = (ObjectNode) McpToolSupport.toolResult(MAPPER,
                "The person did not decide (decline). Nothing was written.", false);
        notDecided.withArray("content").insertObject(0).put("type", "text").put("text", "The pinned Branch was merged.")
                .putObject("_meta").put(McpGonePin.NOTICE_META, true);

        JsonNode out = results.attach("EditColumnLabel", McpToolSupport.toolResult(MAPPER, decided, false));
        JsonNode text = results.attach("EditColumnLabel", notDecided);

        assertThat(out.get("structuredContent")).isEqualTo(MAPPER.readTree(decided));
        assertThat(text.path("structuredContent").path("result").asText())
                .isEqualTo("The person did not decide (decline). Nothing was written.");
        assertThat(text.get("content")).isEqualTo(notDecided.get("content"));
    }

    @Test
    void theListGainsHintsAndSchemasOnlyOnTheToolsThatDeclareThem() throws Exception {
        JsonNode list = MAPPER.readTree("{\"tools\":[{\"name\":\"ListSuggestions\",\"inputSchema\":{\"type\":\"object\"}},"
                + "{\"name\":\"EditTable\",\"inputSchema\":{\"type\":\"object\"}},"
                + "{\"name\":\"remote__search\",\"inputSchema\":{\"type\":\"object\"}}]}");

        JsonNode out = results.describe(list);

        JsonNode listSuggestions = out.path("tools").get(0);
        assertThat(listSuggestions.path("annotations").path("readOnlyHint").asBoolean()).isTrue();
        assertThat(listSuggestions.get("outputSchema")).isEqualTo(MAPPER.readTree(SCHEMA));
        JsonNode editTable = out.path("tools").get(1);
        assertThat(editTable.path("annotations").path("destructiveHint").asBoolean()).isTrue();
        assertThat(editTable.has("outputSchema")).isFalse();
        assertThat(out.path("tools").get(2)).isEqualTo(list.path("tools").get(2));
        assertThat(list.path("tools").get(0).has("annotations")).as("the input is not changed").isFalse();
    }
}
