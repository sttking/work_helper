package com.daquv.quviagent.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * invariant — one session as two people record it: the person who started a workflow reads all of it, the other reads none
 * of what the agent made for the first until it is shared, with no workflow event, no tool call and no hole in the numbers, and
 * the shared answer arrives as one more event after the ones they had.
 */
class StreamRequesterScopeTest {

    private final List<JsonNode> ada = Contracts.streamEvents("requester-scope.ada.ndjson");
    private final List<JsonNode> bo = Contracts.streamEvents("requester-scope.bo.ndjson");

    private static Set<String> types(List<JsonNode> events, String field) {
        return events.stream().filter(e -> Unions.hasEntry(e)).map(e -> Unions.entryOf(e).path(field).asText())
                .collect(Collectors.toSet());
    }

    @Test
    void everyLineIsAKnownEventAndEachRecordNumbersItsEventsByOneWithNoHole() throws Exception {
        for (List<JsonNode> view : List.of(ada, bo)) {
            for (int i = 0; i < view.size(); i++) {
                JsonNode e = view.get(i);
                assertThat(Unions.readEvent(e)).as(e.toString()).isNotInstanceOf(JsonNode.class);
                if (Unions.hasEntry(e)) {
                    assertThat(Unions.readEntry(Unions.entryOf(e))).as(e.toString()).isNotInstanceOf(JsonNode.class);
                }
                assertThat(e.get("seq").asLong()).isEqualTo(i + 1L);
            }
        }
    }

    @Test
    void theRequesterReadsAllOfItAndWhatTheAgentMadeIsMarkedForThemAlone() {
        assertThat(ada).extracting(e -> e.path("type").asText()).contains("workflow.started", "workflow.completed");
        assertThat(types(ada, "type")).contains("toolCall", "agentMessage", "userMessage");
        assertThat(ada).filteredOn(e -> Unions.hasEntry(e) && !Unions.entryOf(e).path("type").asText().equals("userMessage"))
                .filteredOn(e -> e.get("seq").asInt() < 11)
                .allSatisfy(e -> assertThat(Unions.entryOf(e).path("visibility").asText()).isEqualTo("requester"));
        assertThat(ada).filteredOn(e -> Unions.hasEntry(e) && Unions.entryOf(e).path("type").asText().equals("userMessage"))
                .allSatisfy(e -> assertThat(Unions.entryOf(e).has("visibility")).isFalse());
    }

    @Test
    void theOtherPersonReadsNoWorkflowEventNoToolCallAndNothingMarkedForAnotherUntilTheShare() {
        assertThat(bo).extracting(e -> e.path("type").asText()).doesNotContain("workflow.started", "workflow.completed",
                "message.started", "node.started", "message.delta", "tool.progress", "usage");
        assertThat(types(bo, "type")).doesNotContain("toolCall", "question", "confirmation", "task");
        assertThat(bo).filteredOn(e -> Unions.hasEntry(e)).allSatisfy(e -> assertThat(Unions.entryOf(e).has("visibility"))
                .as("nothing the other person is given is marked for someone else").isFalse());
        Set<String> adaIds = ada.stream().filter(e -> Unions.hasEntry(e)).map(e -> Unions.entryOf(e).path("id").asText())
                .collect(Collectors.toSet());
        assertThat(bo).filteredOn(e -> Unions.hasEntry(e)).extracting(e -> Unions.entryOf(e).path("id").asText())
                .isSubsetOf(adaIds);
    }

    @Test
    void theSharedAnswerIsOneMoreEventAfterEverythingTheOtherPersonHadAndOnlyTheAnswer() {
        JsonNode sharedForBo = bo.stream().filter(e -> "agentMessage".equals(Unions.entryOf(e).path("type").asText()))
                .findFirst().orElseThrow();
        JsonNode lastBeforeIt = bo.stream().filter(e -> e.get("seq").asInt() < sharedForBo.get("seq").asInt())
                .reduce((first, second) -> second).orElseThrow();
        assertThat(sharedForBo.get("seq").asInt()).isEqualTo(lastBeforeIt.get("seq").asInt() + 1);
        assertThat(bo.stream().filter(e -> "agentMessage".equals(Unions.entryOf(e).path("type").asText()))).hasSize(1);
        JsonNode adaShare = ada.stream().filter(e -> "agentMessage".equals(Unions.entryOf(e).path("type").asText()))
                .reduce((first, second) -> second).orElseThrow();
        assertThat(Unions.entryOf(adaShare)).isEqualTo(Unions.entryOf(sharedForBo));
    }
}
