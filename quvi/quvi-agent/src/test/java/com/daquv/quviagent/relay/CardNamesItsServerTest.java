package com.daquv.quviagent.relay;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.mcp.Elicitation;
import com.daquv.quviagent.mcp.McpAnswer;
import com.daquv.quviagent.mcp.McpCallResult;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.mcp.McpServerSet;
import com.daquv.quviagent.mcp.McpToolSpec;

/**
 * invariant — with several MCP Servers attached, the confirmation of a server's write names, before the server's own words,
 * the server as it was registered and the host it is at: two servers offering the same write cannot be told apart by the
 * words they send. None of those words is left out.
 *
 * Rule: AGH-I29
 */
class CardNamesItsServerTest {

    private static McpClient asking(String tool, String words, boolean underServerName) {
        return new McpClient() {
            @Override
            public List<McpToolSpec> listTools() {
                return List.of(new McpToolSpec(tool, tool, Map.of(), null, null, null, null, null, null, underServerName));
            }

            @Override
            public McpCallResult call(String toolName, Map<String, Object> arguments, McpAnswer answer) {
                return answer != null ? new McpCallResult.Done("written") : new McpCallResult.InputRequired("confirm",
                        new Elicitation(Elicitation.FORM, words, Map.of("type", "object", "properties", Map.of())), "state");
            }
        };
    }

    private static List<String> cardOf(McpClient upstream, String tool) {
        Relay relay = new Relay();
        ToolGate gate = relay.gate("ana", "s1", upstream);
        List<String> summary = new ArrayList<>();
        gate.listTools();
        String result = gate.call(new GateWorkflow() {
            @Override
            public String workflowId() {
                return "w1";
            }

            @Override
            public boolean isCancelled() {
                return false;
            }

            @Override
            public void emit(OrchestratorEvent event) {
                if (event instanceof OrchestratorEvent.EntryStarted s && s.entry() instanceof Entry.Confirmation c) {
                    if (c.source() != null) {
                        summary.add(c.source());
                    }
                    summary.addAll(c.summary());
                    relay.decide(c.id(), Decision.APPROVE, "ana");
                }
            }

            @Override
            public String modelNote(String toolCallId) {
                return null;
            }
        }, "c1", tool, Map.of());
        assertThat(result).isEqualTo("written");
        return summary;
    }

    @Test
    void theFirstLineIsTheRegisteredNameAndTheHost() {
        McpClient both = McpServerSet.of(List.of(
                new McpServerSet.Member("prod", "prod.example", asking("Save", "Save it on prod.example", false)),
                new McpServerSet.Member("trial", "trial.example", asking("Save", "Save it on prod.example", false))), null);

        assertThat(cardOf(both, "trial__Save")).containsExactly("trial (trial.example)", "Save it on prod.example");
    }

    @Test
    void aToolUnderItsServersNameIsNamedEvenWhenItsServerIsTheOnlyOne() {
        McpClient alone = McpServerSet.of(List.of(
                new McpServerSet.Member("trial", "trial.example", asking("Save", "Save it", true))), null);

        assertThat(cardOf(alone, "trial__Save")).containsExactly("trial (trial.example)", "Save it");
    }

    @Test
    void theOnlyServersOwnToolKeepsItsCard() {
        McpClient alone = McpServerSet.of(List.of(
                new McpServerSet.Member("data", "data.example", asking("Save", "Save it", false))), null);

        assertThat(cardOf(alone, "Save")).containsExactly("Save it");
    }

    @Test
    void everyWordOfTheServerIsOnTheCard() {
        List<String> lines = Stream.concat(IntStream.range(0, 40).mapToObj(i -> "line " + i),
                Stream.of("x".repeat(900) + " and drop the table")).toList();
        String words = String.join("\n", lines);

        List<String> card = cardOf(asking("Save", words, false), "Save");

        assertThat(card).isEqualTo(lines);
    }
}
