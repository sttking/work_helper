package com.daquv.quviagent.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** invariant — the recorded stream is made of events the agent's types read, its seq grows by one, and it holds the four scenarios. */
class StreamBasicWorkflowTest {

    private final List<JsonNode> events = Contracts.streamEvents();

    @Test
    void everyLineIsAKnownEventTypeThatParses() throws Exception {
        for (JsonNode e : events) {
            assertThat(Unions.readEvent(e)).as(e.toString()).isNotInstanceOf(JsonNode.class);
            if (Unions.hasEntry(e)) {
                assertThat(Unions.readEntry(Unions.entryOf(e))).as(e.toString()).isNotInstanceOf(JsonNode.class);
            }
        }
    }

    @Test
    void seqIncreasesByOneWithinTheSession() {
        for (int i = 0; i < events.size(); i++) {
            assertThat(events.get(i).get("seq").asLong()).isEqualTo(i + 1L);
        }
    }

    @Test
    void joinedMessageAppearsAsUserMessageJoined() {
        assertThat(completedEntries("userMessage")).anyMatch(i -> i.path("joined").asBoolean(false));
    }

    @Test
    void questionGoesOpenThenAnswered() {
        assertThat(entryStates("question")).containsExactly("open", "answered");
    }

    @Test
    void questionCarriesItsCardAndTheAnswerTheCardGave() {
        List<JsonNode> questions = completedEntries("question");
        assertThat(questions).singleElement().satisfies(q -> {
            assertThat(q.at("/questions/0/header").asText()).isEqualTo("Universe");
            assertThat(q.at("/questions/0/options")).hasSize(2);
            assertThat(q.path("answer").asText()).isEqualTo("Sales");
        });
    }

    @Test
    void writeConfirmationWaitsThenIsApprovedOrRejected() {
        assertThat(entryStates("confirmation")).containsExactly("waiting", "approved", "waiting", "rejected");
    }

    @Test
    void interruptedWorkflowCompletesAsInterrupted() {
        assertThat(events).anyMatch(e -> e.path("type").asText().equals("workflow.completed")
                && e.path("status").asText().equals("interrupted"));
    }

    @Test
    void everyWorkflowThatStartsCompletes() {
        List<String> started = new ArrayList<>();
        List<String> completed = new ArrayList<>();
        for (JsonNode e : events) {
            if (e.path("type").asText().equals("workflow.started")) {
                started.add(e.get("workflowId").asText());
            } else if (e.path("type").asText().equals("workflow.completed")) {
                completed.add(e.get("workflowId").asText());
            }
        }
        assertThat(completed).isEqualTo(started);
    }

    private List<JsonNode> completedEntries(String type) {
        return events.stream().filter(e -> Unions.isEntry(e, "completed"))
                .map(e -> Unions.entryOf(e)).filter(i -> i.path("type").asText().equals(type)).toList();
    }

    private List<String> entryStates(String type) {
        return events.stream().filter(e -> Unions.hasEntry(e))
                .map(e -> Unions.entryOf(e)).filter(i -> i.path("type").asText().equals(type))
                .map(i -> i.path("state").asText()).toList();
    }
}
