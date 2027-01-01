package com.daquv.quviagent.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** invariant — in a workflow with subagents every task hangs off a delegate call that began before it, and every child tool call off a task that began before it. */
class StreamSubagentWorkflowTest {

    private final List<JsonNode> events = Contracts.streamEvents("subagent-workflow.ndjson");

    @Test
    void everyLineParsesAsAKnownEventAndEntry() throws Exception {
        for (JsonNode e : events) {
            assertThat(Unions.readEvent(e)).as(e.toString()).isNotInstanceOf(JsonNode.class);
            if (Unions.hasEntry(e)) {
                assertThat(Unions.readEntry(Unions.entryOf(e))).as(e.toString()).isNotInstanceOf(JsonNode.class);
            }
        }
    }

    @Test
    void aTaskNamesTheDelegateCallThatBeganItAndAChildToolCallNamesItsTask() {
        Set<String> calls = new HashSet<>();
        Set<String> tasks = new HashSet<>();
        for (JsonNode e : events) {
            JsonNode entry = Unions.entryOf(e);
            if (!Unions.isEntry(e, "started")) {
                continue;
            }
            String type = entry.path("type").asText();
            if (type.equals("task")) {
                assertThat(calls).as("task %s", entry.path("id").asText()).contains(entry.path("parentId").asText());
                tasks.add(entry.path("id").asText());
            } else if (type.equals("toolCall")) {
                if (entry.has("parentId")) {
                    assertThat(tasks).as("tool call %s", entry.path("id").asText()).contains(entry.path("parentId").asText());
                } else {
                    calls.add(entry.path("id").asText());
                }
            }
        }
        assertThat(tasks).containsExactlyInAnyOrder("tk1", "tk2");
    }

    @Test
    void everyTaskEndsInOneOfTheFourStates() {
        List<String> ended = events.stream().filter(e -> Unions.isEntry(e, "completed"))
                .map(e -> Unions.entryOf(e)).filter(i -> i.path("type").asText().equals("task"))
                .map(i -> i.path("state").asText()).toList();
        assertThat(ended).containsExactly("ok", "fail");
    }
}
