package com.daquv.quviagent.runtime.tool;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.mcp.McpAnswer;
import com.daquv.quviagent.mcp.McpCallResult;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.mcp.McpClientException;
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Purpose: invariant — a tool whose server declares an MCP Apps resource for its result becomes a card in the turn,
 * whatever the tool is called: the sentence it filled gets an id after the ones earlier turns handed out, the model is told
 * to point at it instead of restating it, the answer shows the card in place and the history keeps the sentence the person
 * saw. A tool without that mark is not this handler's, and a failed call leaves no card.
 *
 * Rule: MC-C5
 */
class CardToolHandlerTest {

    private static final String CARD_TOOL = "FillSentence";

    private final List<String> calls = new CopyOnWriteArrayList<>();
    private final List<Map<String, Object>> arguments = new CopyOnWriteArrayList<>();
    private final List<OrchestratorEvent> events = new CopyOnWriteArrayList<>();
    private Function<String, McpCallResult> server = tool -> new McpCallResult.Done("{}");

    private final McpClient upstream = new McpClient() {
        @Override
        public List<McpToolSpec> listTools() {
            return List.of();
        }

        @Override
        public McpCallResult call(String toolName, Map<String, Object> args, McpAnswer answer) {
            calls.add(toolName);
            arguments.add(args);
            return server.apply(toolName);
        }
    };

    private final WorkflowControl control = new WorkflowControl("wf-chat", events::add);

    private CardToolHandler handler(List<LlmMessage> earlier) {
        return new CardToolHandler(new Relay(RelaySettings.DEFAULT, Clock.systemUTC(), AuditLog.none())
                .gate("owner-1", "conv-1", upstream), Set.of(CARD_TOOL), earlier);
    }

    private static McpCallResult filled(String sentence) {
        ObjectNode structured = JsonMappers.DEFAULT.createObjectNode().put("text", sentence);
        structured.putArray("parts").addObject().put("text", sentence);
        structured.putArray("tables");
        return new McpCallResult.Done("{\"text\":\"" + sentence + "\",\"notice\":\"Show `text` to the user as it is\"}",
                structured);
    }

    @Test
    void aResultThatIsNotASentenceCardIsLeftToTheScreenTheToolNames_andNoResultIsKept() throws Exception {
        CardToolHandler handler = new CardToolHandler(new Relay(RelaySettings.DEFAULT, Clock.systemUTC(), AuditLog.none())
                .gate("owner-1", "conv-1", upstream), Map.of(CARD_TOOL, "ui://any/card", "ShowRows", "ui://any/rows"), List.of());
        ObjectNode page = JsonMappers.DEFAULT.createObjectNode();
        page.putArray("rows").add("never carried");
        server = tool -> "ShowRows".equals(tool) ? new McpCallResult.Done("{\"rowsInPage\":1}", page) : filled("Sales were 3.");

        String shown = handler.execute(control, "call-rows", "ShowRows", Map.of("table", "Orders"));
        handler.execute(control, "call-card", CARD_TOOL, Map.of());

        assertThat(shown).as("what the model reads is the tool's own text").isEqualTo("{\"rowsInPage\":1}");
        assertThat(handler.screenOf("call-rows")).isEqualTo("ui://any/rows");
        assertThat(handler.screenOf("call-card")).as("a sentence card has its own place").isNull();
        assertThat(handler.screenOf("call-unknown")).isNull();
    }

    @Test
    void theToolsAreTheOnesWhoseServerDeclaresAResultResource() {
        McpToolSpec card = new McpToolSpec(CARD_TOOL, "", Map.of(), null, true, Map.of(), "ui://any/card");
        McpToolSpec plain = new McpToolSpec("AskSomething", "", Map.of());

        assertThat(CardToolHandler.cardTools(List.of(card, plain))).containsExactly(CARD_TOOL);
        assertThat(handler(List.of()).canHandle("AskSomething")).isFalse();
    }

    @Test
    void theFilledSentenceIsACard_andTheModelIsToldToPointAtItInsteadOfRestatingIt() throws Exception {
        server = tool -> filled("Sales were 120.");
        CardToolHandler handler = handler(List.of());

        String text = handler.execute(control, "c1", CARD_TOOL, Map.of("template", "Sales were {x}."));

        assertThat(calls).containsExactly(CARD_TOOL);
        assertThat(arguments.get(0)).isEqualTo(Map.of("template", "Sales were {x}."));
        JsonNode read = JsonMappers.DEFAULT.readTree(text);
        assertThat(read.path("id").asText()).isEqualTo("dr_1");
        assertThat(read.path("notice").asText()).contains("[[data_response:dr_1]]").contains("do not write the sentence")
                .contains("call " + CARD_TOOL + " again");
        AnswerShaper.Shaped shaped = handler.shape("Here it is.\n\n[[data_response:dr_1]]\n\nSales were 120.");
        assertThat(shaped.cards()).extracting(Entry.DataResponse::id, Entry.DataResponse::text)
                .containsExactly(Tuple.tuple("dr_1", "Sales were 120."));
        assertThat(shaped.screenText()).isEqualTo("Here it is.\n\n[[data_response:dr_1]]");
        assertThat(shaped.historyText()).isEqualTo("Here it is.\n\nSales were 120.");
        assertThat(handler.shape("again").cards()).as("a card is shown once").isEmpty();
    }

    @Test
    void aToolErrorLeavesNoCard() {
        server = tool -> {
            throw new McpClientException("template not filled", null, true, "TEMPLATE_NOT_FILLED");
        };
        CardToolHandler handler = handler(List.of());

        String text = handler.execute(control, "c1", CARD_TOOL, Map.of("template", "x"));

        assertThat(ToolResponse.isError(text)).isTrue();
        assertThat(handler.shape("answer").cards()).isEmpty();
    }

    @Test
    void aLaterTurnsCardDoesNotTakeAnIdAnEarlierTurnHandedOut_andAnEarlierMarkerStillOpensItsOwnCard() {
        List<LlmMessage> earlier = List.of(LlmMessage.user("q1"),
                LlmMessage.toolResult("m1", "{\"text\":\"Old sentence.\",\"id\":\"dr_1\","
                        + "\"notice\":\"Put [[data_response:dr_1]] in your answer\"}"),
                LlmMessage.assistant("Old sentence."));
        server = tool -> filled("New sentence.");
        CardToolHandler handler = handler(earlier);

        handler.execute(control, "c1", CARD_TOOL, Map.of("template", "New {x}."));
        AnswerShaper.Shaped shaped = handler.shape("[[data_response:dr_2]]\n\nCompared with [[data_response:dr_1]].");

        assertThat(shaped.cards()).extracting(Entry.DataResponse::id).containsExactly("dr_2", "dr_1");
        assertThat(shaped.historyText()).isEqualTo("New sentence.\n\nCompared with Old sentence..");
    }
}
