package com.daquv.quviagent.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * invariant — in a session with several people every entry names who wrote it, a message that called no agent has no workflow,
 * and a workflow's user message is written by the person who started it.
 */
class StreamTwoPeopleTest {

    private final List<JsonNode> events = Contracts.streamEvents("two-people.ndjson");

    @Test
    void everyLineIsAKnownEventTypeThatParsesAndSeqGrowsByOne() throws Exception {
        for (int i = 0; i < events.size(); i++) {
            JsonNode e = events.get(i);
            assertThat(Unions.readEvent(e)).as(e.toString()).isNotInstanceOf(JsonNode.class);
            if (Unions.hasEntry(e)) {
                assertThat(Unions.readEntry(Unions.entryOf(e))).as(e.toString()).isNotInstanceOf(JsonNode.class);
            }
            assertThat(e.get("seq").asLong()).isEqualTo(i + 1L);
        }
    }

    @Test
    void everyEntryNamesItsAuthorAndAMessageThatCalledNoAgentHasNoWorkflow() {
        List<JsonNode> entries = events.stream().filter(e -> Unions.hasEntry(e)).toList();
        assertThat(entries).isNotEmpty().allSatisfy(e -> {
            assertThat(Unions.entryOf(e).path("author").path("kind").asText()).isIn("person", "agent");
            assertThat(Unions.entryOf(e).path("author").path("id").asText()).isNotBlank();
        });
        assertThat(entries).filteredOn(e -> !e.has("workflowId")).extracting(e -> Unions.entryOf(e).path("type").asText())
                .containsOnly("userMessage");
        assertThat(entries).filteredOn(e -> !e.has("workflowId")).hasSize(2);
    }

    @Test
    void theWorkflowsUserMessageIsWrittenByWhoStartedItAndTheAgentWritesTheRest() {
        JsonNode inWorkflow = events.stream().filter(e -> Unions.hasEntry(e) && e.has("workflowId")).map(e -> Unions.entryOf(e))
                .filter(i -> i.path("type").asText().equals("userMessage")).findFirst().orElseThrow();
        JsonNode earlier = events.stream().filter(e -> Unions.hasEntry(e) && !e.has("workflowId")).map(e -> Unions.entryOf(e))
                .reduce((first, second) -> second).orElseThrow();
        assertThat(inWorkflow.path("author").path("id").asText()).isEqualTo(earlier.path("author").path("id").asText());
        assertThat(events.stream().filter(e -> Unions.hasEntry(e) && e.has("workflowId")).map(e -> Unions.entryOf(e))
                .filter(i -> !i.path("type").asText().equals("userMessage")))
                .allSatisfy(i -> assertThat(i.path("author").path("kind").asText()).isEqualTo("agent"));
    }
}
