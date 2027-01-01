package com.daquv.quvi.service.sl.retrieval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.daquv.quvi.service.SettingService;

import static com.daquv.quvi.fixture.JsonMaps.listAt;

/**
 * Purpose: invariant — a turned-on Expression Linking chooses among every Expression in scope with no fixed count, a
 * handful included, and the turn's retrieval keeps what the head chose; when it cannot judge, lexical search chooses as
 * before, and the turn's retrieval keeps why the node set to judge fell back.
 *
 * Rule: SLR-I4
 */
@ExtendWith(MockitoExtension.class)
class ExpressionLinkingRetrievalTest {

    @Mock
    private ExpressionRetrieverLoader retrieverLoader;
    @Mock
    private ExpressionScopeResolver scopeResolver;
    @Mock
    private SettingService settingService;

    private ExpressionRetrievalApplier applier;

    @BeforeEach
    void setUp() {
        applier = new ExpressionRetrievalApplier(retrieverLoader, scopeResolver, settingService);
        lenient().when(settingService.resolveExpressionTopK(100L)).thenReturn(30);
    }

    @Test
    void theHeadChoosesAmongAHandfulThatLexicalSearchWouldGiveWhole() {
        Map<String, Object> schema = schemaWith(5);
        AtomicReference<RetrievalOutcome> outcome = new AtomicReference<>();
        ExpressionLinker linker = (universe, workflow, query, candidates, conversation, fellBack) -> {
            assertThat(candidates).hasSize(5);
            return Optional.of(new ExpressionLinker.Linked(List.of("expr_body_2", "expr_body_4"),
                    Map.of("backend", "HEAD", "headId", 9L)));
        };

        ExpressionRetrievalApplier.Kept kept = applier.apply(schema, 100L, "user1", "monthly sales", null, outcome::set,
                new ExpressionRetrievalApplier.Linking(linker, 1L, "wf-1", "monthly sales", null));

        assertThat(kept.exprs()).containsExactly("expr_body_2", "expr_body_4");
        assertThat(kept.linked()).as("the head chose them; their order is the groups', not a rank").isTrue();
        assertThat(listAt(schema, "expressions")).extracting(e -> e.get("expr")).containsExactly("expr_body_2",
                "expr_body_4");
        assertThat(outcome.get().decision()).containsEntry("headId", 9L);
        assertThat(outcome.get().candidates()).isEqualTo(5);
        verifyNoInteractions(retrieverLoader);
    }

    @Test
    void whenTheHeadCannotJudgeLexicalSearchChoosesAsBefore() {
        Map<String, Object> schema = schemaWith(5);
        AtomicReference<RetrievalOutcome> outcome = new AtomicReference<>();
        ExpressionLinker cannot = (universe, workflow, query, candidates, conversation, fellBack) -> Optional.empty();

        ExpressionRetrievalApplier.Kept kept = applier.apply(schema, 100L, "user1", "monthly sales", null, outcome::set,
                new ExpressionRetrievalApplier.Linking(cannot, 1L, "wf-1", "monthly sales", null));

        assertThat(kept.exprs()).as("no more than K: every Expression in scope, not narrowed").isEmpty();
        assertThat(listAt(schema, "expressions")).hasSize(5);
        assertThat(outcome.get().decision()).isNull();
    }

    @Test
    void whenANodeSetToJudgeFallsBackTheLexicalRecordCarriesWhy() {
        Map<String, Object> schema = schemaWith(5);
        AtomicReference<RetrievalOutcome> outcome = new AtomicReference<>();
        ExpressionLinker rests = (universe, workflow, query, candidates, conversation, fellBack) -> {
            fellBack.accept(Map.of("backend", "LEXICAL", "reason", "PROMPT_CHANGED"));
            return Optional.empty();
        };

        ExpressionRetrievalApplier.Kept kept = applier.apply(schema, 100L, "user1", "monthly sales", null, outcome::set,
                new ExpressionRetrievalApplier.Linking(rests, 1L, "wf-1", "monthly sales", null));

        assertThat(kept.exprs()).as("lexical chose as before").isEmpty();
        assertThat(listAt(schema, "expressions")).hasSize(5);
        assertThat(outcome.get().decision()).containsEntry("backend", "LEXICAL").containsEntry("reason", "PROMPT_CHANGED");
    }

    @Test
    void aBlankQuestionIsNotJudged() {
        Map<String, Object> schema = schemaWith(5);
        ExpressionLinker linker = (universe, workflow, query, candidates, conversation, fellBack) -> {
            throw new AssertionError("must not be asked");
        };

        applier.apply(schema, 100L, "user1", "monthly sales", null, null,
                new ExpressionRetrievalApplier.Linking(linker, 1L, "wf", " ", null));

        assertThat(listAt(schema, "expressions")).hasSize(5);
    }

    @Test
    void theHeadJudgesTheQuestionNotTheSearchQueryWithItsConversation() {
        Map<String, Object> schema = schemaWith(5);
        AtomicReference<String> asked = new AtomicReference<>();
        ExpressionLinker linker = (universe, workflow, question, candidates, conversation, fellBack) -> {
            asked.set(question);
            return Optional.of(new ExpressionLinker.Linked(List.of("expr_body_1"), Map.of("backend", "HEAD")));
        };

        applier.apply(schema, 100L, "user1", "and by branch? monthly sales last year", null, null,
                new ExpressionRetrievalApplier.Linking(linker, 1L, "wf", "and by branch?", null));

        assertThat(asked.get()).isEqualTo("and by branch?");
    }

    private static Map<String, Object> schemaWith(int count) {
        Map<String, Object> schema = new LinkedHashMap<>();
        List<Map<String, Object>> expressions = new ArrayList<>(count);
        for (int i = 1; i <= count; i++) {
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("name", "e" + i);
            e.put("expr", "expr_body_" + i);
            expressions.add(e);
        }
        schema.put("expressions", expressions);
        return schema;
    }
}
