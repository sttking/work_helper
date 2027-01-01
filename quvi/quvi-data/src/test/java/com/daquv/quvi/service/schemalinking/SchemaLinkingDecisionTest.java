package com.daquv.quvi.service.schemalinking;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.service.decision.DecisionNodeSpec;
import com.daquv.quvi.service.decision.PackedLinkingSpec;
import com.daquv.quvi.service.agent.StandardStep;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — Schema Linking lists every candidate table in one prompt, in the node's own prompt, and puts one
 * answer line per candidate after the whole list; custom context is not read, and training and serving render the same
 * text from the same candidates. A head fits only the prompt it was trained on, so the hash moves with the prompt and the
 * answer lines' wording.
 *

 */
class SchemaLinkingDecisionTest {

    private static final SchemaLinkingDecision SPEC = SchemaLinkingDecision.SPEC;
    private static final String USER = "{custom_context}\nTables: {table_list}\nQuestion: {user_question}";

    private static StandardStep step(String system, String user) {
        return new StandardStep(NodeType.SCHEMA_LINKING, system, user,
                List.of(), null, null, null, false);
    }

    private static ObjectNode input(String table, String description) {
        ObjectNode in = JsonMappers.DEFAULT.createObjectNode();
        in.put("question", "monthly sales by branch");
        in.put("table", table);
        in.put("description", description);
        return in;
    }

    private static final List<SchemaLinkingDecision.Candidate> CANDIDATES = List.of(
            new SchemaLinkingDecision.Candidate("SALES", "sales by branch"),
            new SchemaLinkingDecision.Candidate("지점", "지점 목록"),
            new SchemaLinkingDecision.Candidate("STOCK", ""));
    private static final List<PackedLinkingSpec.Candidate> PACKED = CANDIDATES.stream()
            .map(c -> new PackedLinkingSpec.Candidate(c.table(), c.description())).toList();

    @Test
    void everyCandidateIsInTheListAndCustomContextIsNotRead() {
        DecisionNodeSpec.Prompt prompt = SPEC.render(step("pick tables", USER), "monthly sales", CANDIDATES);

        assertThat(prompt.user()).contains("\"table_name\" : \"SALES\"", "\"table_name\" : \"지점\"",
                "\"table_name\" : \"STOCK\"", "monthly sales").doesNotContain("{custom_context}", "{table_list}");
        assertThat(prompt.user()).contains("\nSALES:\n지점:\nSTOCK:");
    }

    @Test
    void anAnswerLineFollowsTheWholeListSoEveryAnswerSlotSeesEveryCandidate() {
        String user = SPEC.render(step("s", USER), "q", CANDIDATES).user();

        int lastCandidate = user.indexOf("\"table_name\" : \"STOCK\"");
        assertThat(user.indexOf("\nSALES:")).isGreaterThan(lastCandidate);
    }

    @Test
    void aNodeWithoutASystemPromptStillGivesTheModelAnInstruction() {
        assertThat(SPEC.render(step(null, USER), "q", CANDIDATES).system()).isNotBlank();
    }

    @Test
    void oneCandidateAloneCannotBeRendered() {
        assertThatThrownBy(() -> SPEC.render(step("s", USER), SPEC.normalize(input("SALES", "d"))))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThat(SPEC.packed()).isTrue();
    }

    @Test
    void trainingAndServingRenderTheSameTextFromTheSameCandidates() {
        ObjectNode a = SPEC.normalize(input("SALES", "d ".repeat(400)));
        ObjectNode b = SPEC.normalize(input(" SALES ", "d ".repeat(400)));

        assertThat(a).isEqualTo(b);
        assertThat(a.path("description").asText()).as("folded to one line, never cut").isEqualTo("d ".repeat(400).trim());
        assertThat(PackedLinkingSpec.flatten("a\n\n  b\tc")).isEqualTo("a b c");
    }

    @Test
    void theListIsReadFromTheGenerationPromptWhetherOrNotTheBindingsAreGrouped() {
        String grouped = "{\"groups\":[{\"dialect\":null,\"tables\":[{\"table_name\":\"SALES\",\"description\":\"s\"}],"
                + "\"joins\":[]}]}";
        String single = "{\"tables\":[{\"table_name\":\"SALES\",\"description\":\"s\"}],\"joins\":[]}";

        assertThat(SchemaLinkingDecision.candidatesOf(grouped, List.of("SALES", "USERS")))
                .containsExactly(new SchemaLinkingDecision.Candidate("SALES", "s"),
                        new SchemaLinkingDecision.Candidate("USERS", ""));
        assertThat(SchemaLinkingDecision.candidatesOf(single, List.of("SALES")))
                .containsExactly(new SchemaLinkingDecision.Candidate("SALES", "s"));
        assertThatThrownBy(() -> SchemaLinkingDecision.candidatesOf("{not json", List.of("SALES")))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void theHashMovesWithThePromptAndNotWithTheCandidates() {
        assertThat(SPEC.promptHash(step("s", USER))).isEqualTo(SPEC.promptHash(step("s", USER)))
                .isNotEqualTo(SPEC.promptHash(step("s2", USER))).isNotEqualTo(SPEC.promptHash(step("s", USER + " ")));
    }

    @Test
    void anInputWithoutATableOrQuestionIsRefused() {
        assertThatThrownBy(() -> SPEC.normalize(input(" ", "d"))).isInstanceOf(IllegalArgumentException.class);
        ObjectNode noQuestion = input("SALES", "d");
        noQuestion.put("question", " ");
        assertThatThrownBy(() -> SPEC.normalize(noQuestion)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theNodeAsksYesNoAndImportsFromEvalCasesNotFromTrace() {
        assertThat(SPEC.labels()).containsExactly("Y", "N");
        assertThat(SPEC.meanings()).containsExactly("true", "false");
        assertThat(SPEC.importsFromTrace()).isFalse();
        assertThat(SPEC.importsFromEvalCases()).isTrue();
        assertThat(SPEC.itemName(input("SALES", "d"))).isEqualTo("SALES");
    }
}
