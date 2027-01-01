package com.daquv.quvi.service.decision;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.dto.decision.DecisionExampleDto;
import com.daquv.quvi.dto.decision.DecisionExamplePageDto;
import com.daquv.quvi.dto.decision.DecisionServedDto;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.MainVersionNotWritableException;
import com.daquv.quvi.repository.DecisionHeadRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Purpose: invariant — the answer of a Training Example is picked by a person. A turn taken from the Trace comes in with
 * no answer; the verdict that turn reached rides beside it as a reference and is never copied into the answer, so it
 * stays out of training until a person picks. A turn is taken once, only from the caller's Universe, and an answer
 * outside the node's choices is refused. Examples are a Version's values: they are written on a Branch only, and a Universe's
 * other Version does not see them. What a head picked in service is
 * sampled per pick with the reference hidden until answered, and only those samples, never an imported turn,
 * are measured against the answers people pick; what a
 * sample can draw is counted without writing, on main too, so a person learns there is nothing to draw before main asks
 * for a Branch; a node whose
 * candidates share one prompt is sampled and answered a whole turn at a time, so training never draws a cut candidate
 * list, and its served turn counts as covered only when the head picked every needed candidate, once every candidate it judged is in
 * the Training Set and answered. The list counts, per answer, the examples a Training Run draws — used and answered —
 * beside the least a start needs, so the screen tells what is missing before a start is refused.
 *
 * Rule: DN-I3, DN-I8, DN-I11, DN-I16
 */
class DecisionTrainingSetTest extends BaseUniverseIntegrationTest {

    private static final NodeType NODE = NodeType.LABEL_REVIEW;

    private Long universe;
    private Long other;
    /** 쓸 수 있는 Branch — Training Set 의 쓰기는 main 에 걸리지 않는다. */
    private Long branch;

    @Autowired
    private DecisionTrainingSetService trainingSet;
    @Autowired
    private DecisionTurnInputs turnInputs;
    @Autowired
    private WorkflowRepository workflows;
    @Autowired
    private DecisionHeadRepository headRepository;
    @Autowired
    private SlVersionService versionService;

    @BeforeEach
    void versions() {
        universe = universeIdFor(1);
        other = universeIdFor(2);
        versionService.createVersionForUniverse(universe, "init");
        branch = versionService.createBranchForUniverse(universe, "dt-train", "b", "tester").getVersionId();
    }

    // 2026-11-23: a turn with an unjudged column (verdict null) failed the whole import with a NullPointerException
    @Test
    void aPickedAnswerPutsTheExampleIntoTrainingAndAnAnswerOutsideTheChoicesIsRefused() {
        ObjectNode input = JsonMappers.DEFAULT.createObjectNode().put("column", "sale_amt").put("label", "Sales");
        DecisionExampleDto created = trainingSet.create(universe, branch, "user1", NODE, input, null, null);

        trainingSet.update(universe, branch, created.id(), JsonMappers.DEFAULT.createObjectNode().put("answer", "reword"));
        assertThat(trainingSet.labeled(universe, branch, NODE)).hasSize(1);

        assertThatThrownBy(() -> trainingSet.update(universe, branch, created.id(),
                JsonMappers.DEFAULT.createObjectNode().put("answer", "maybe"))).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> trainingSet.get(other, branch, created.id())).isInstanceOf(BusinessException.class);
    }

    @Test
    void theListCountsPerAnswerTheUsedAnsweredExamples() {
        ObjectNode input = JsonMappers.DEFAULT.createObjectNode().put("column", "sale_amt").put("label", "Sales");
        trainingSet.create(universe, branch, "user1", NODE, input.deepCopy().put("column", "c1"), "reword", null);
        trainingSet.create(universe, branch, "user1", NODE, input.deepCopy().put("column", "c2"), "reword", null);
        trainingSet.create(universe, branch, "user1", NODE, input.deepCopy().put("column", "c3"), null, null);
        DecisionExampleDto excluded = trainingSet.create(universe, branch, "user1", NODE,
                input.deepCopy().put("column", "c4"), "asis", null);
        trainingSet.update(universe, branch, excluded.id(), JsonMappers.DEFAULT.createObjectNode().put("status", "EXCLUDED"));

        DecisionExamplePageDto page = trainingSet.list(universe, branch, NODE, "EXCLUDED", null, 0, 1);

        assertThat(page.labeled()).as("unanswered and excluded examples are not drawn; the filter does not narrow it")
                .containsExactly(Map.entry("reword", 2L));
        assertThat(page.labeled().values().stream().mapToLong(Long::longValue).sum())
                .isEqualTo(trainingSet.labeled(universe, branch, NODE).size());
    }

    @Test
    void anExampleIsWrittenOnlyOnABranchNeverOnMain() {
        ObjectNode input = JsonMappers.DEFAULT.createObjectNode().put("column", "sale_amt").put("label", "Sales");

        assertThatThrownBy(() -> trainingSet.create(universe, null, "user1", NODE, input, null, null))
                .as("the active main is read, not written").isInstanceOf(MainVersionNotWritableException.class);
        assertThat(trainingSet.list(universe, null, NODE, null, null, 0, 50).total()).isZero();
    }

    @Test
    void servedAccuracyCountsTheHeadsPickAgainstThePersonsAnswer() {
        servedTurn("wf-dt-6", 8L, "asis", "reword");
        trainingSet.sample(universe, branch, "user1", NODE, 5);
        List<DecisionExampleDto> items = trainingSet.list(universe, branch, NODE, null, null, 0, 50).items().stream()
                .filter(e -> "wf-dt-6".equals(e.sourceWorkflowId())).toList();
        items.forEach(e -> trainingSet.update(universe, branch, e.id(),
                JsonMappers.DEFAULT.createObjectNode().put("answer", "asis")));

        DecisionServedDto served = trainingSet.served(universe, branch, NODE).get(8L);

        assertThat(served.count()).isEqualTo(2);
        assertThat(served.agreed()).as("the reword pick was wrong").isEqualTo(1);
        assertThat(served.byPick().get("reword").agreed()).isZero();
        assertThat(served.weeks()).hasSize(1);
        assertThat(trainingSet.labeled(universe, branch, NODE)).extracting(DecisionTrainingSetService.Labeled::servedPick)
                .contains("asis", "reword");
    }

    private void answerAll(String workflowId, String answer) {
        trainingSet.list(universe, branch, NODE, null, null, 0, 50).items().stream()
                .filter(e -> workflowId.equals(e.sourceWorkflowId()))
                .forEach(e -> trainingSet.update(universe, branch, e.id(),
                        JsonMappers.DEFAULT.createObjectNode().put("answer", answer)));
    }

    /** head 가 대상마다 고른 것과 함께 남은 turn — 판정은 head 가 고른 것과 같다고 둔다. */
    private void servedTurn(String workflowId, long headId, String... picks) {
        workflows.saveAndFlush(Workflow.builder().workflowId(workflowId).universeId(universe).userId("user1")
                .workflowStart(LocalDateTime.now()).build());
        ObjectNode turn = JsonMappers.DEFAULT.createObjectNode();
        turn.put("columns", "");
        turn.put("question", "monthly sales");
        turn.put("sql", "SELECT 1");
        turn.put("semanticReferences", "");
        ArrayNode items = turn.putArray("items");
        for (int i = 0; i < picks.length; i++) {
            items.addObject().put("column", "s_" + i).put("label", "L" + i).put("verdict", picks[i])
                    .put("backend", "HEAD").put("headId", headId).put("headPick", picks[i]);
        }
        turnInputs.record(workflowId, NODE, turn);
    }

    @Test
    void aNodeWhoseCandidatesShareOnePromptIsSampledAWholeTurnAtATime() {
        NodeType table = NodeType.SCHEMA_LINKING;
        linkingTurn("wf-sl-1", 9L, "true", "false", "false", "false");
        linkingTurn("wf-sl-2", 9L, "true", "false", "false", "false");

        Map<String, Integer> drawn = trainingSet.sample(universe, branch, "user1", table, 1);

        assertThat(drawn).as("one turn fills both choices").containsEntry("true", 1).containsEntry("false", 3);
        List<DecisionExampleDto> samples = trainingSet.list(universe, branch, table, null, null, 0, 50).items();
        assertThat(samples).hasSize(4).extracting(DecisionExampleDto::sourceWorkflowId).containsOnly(
                samples.get(0).sourceWorkflowId());
        assertThat(samples).allSatisfy(e -> {
            assertThat(e.source()).isEqualTo("SAMPLE");
            assertThat(e.answer()).isNull();
        });
        assertThat(trainingSet.sample(universe, branch, "user1", table, 1)).as("the other turn, whole")
                .containsEntry("true", 1).containsEntry("false", 3);
        assertThat(trainingSet.sample(universe, branch, "user1", table, 1)).as("a turn is taken once")
                .containsEntry("true", 0).containsEntry("false", 0);
    }

    @Test
    void aLinkingHeadsServedTurnCountsAsCoveredOnlyWhenItPickedEveryNeededCandidate() {
        NodeType table = NodeType.SCHEMA_LINKING;
        linkingTurn("wf-sl-3", 10L, "true", "true", "false");
        linkingTurn("wf-sl-4", 10L, "true", "false", "false");
        trainingSet.sample(universe, branch, "user1", table, 5);
        answer(table, "wf-sl-3", "T0", "true", "T1", "true", "T2", "false");
        answer(table, "wf-sl-4", "T0", "true", "T1", "true");

        DecisionServedDto served = trainingSet.served(universe, branch, table).get(10L);

        assertThat(served.questions()).as("a turn with a candidate left unanswered is not counted yet")
                .isEqualTo(new DecisionServedDto.Questions(1, 1));
        answer(table, "wf-sl-4", "T2", "false");
        assertThat(trainingSet.served(universe, branch, table).get(10L).questions())
                .as("wf-sl-4 missed the needed T1").isEqualTo(new DecisionServedDto.Questions(2, 1));
        assertThat(trainingSet.served(universe, branch, NODE)).as("a node that picks one choice has no question count")
                .allSatisfy((head, s) -> assertThat(s.questions()).isNull());
    }

    @Test
    void aLinkingHeadsServedTurnWithAJudgedCandidateOutOfTheTrainingSetIsNotCounted() {
        NodeType table = NodeType.SCHEMA_LINKING;
        linkingTurn("wf-sl-5", 11L, "true", "false", "false");
        trainingSet.sample(universe, branch, "user1", table, 5);
        answer(table, "wf-sl-5", "T0", "true", "T1", "true", "T2", "false");
        assertThat(trainingSet.served(universe, branch, table).get(11L).questions())
                .isEqualTo(new DecisionServedDto.Questions(1, 0));

        trainingSet.list(universe, branch, table, null, null, "wf-sl-5", 0, 50).items().stream()
                .filter(e -> "T1".equals(e.input().path("table").asText()))
                .forEach(e -> trainingSet.delete(universe, branch, e.id()));

        assertThat(trainingSet.served(universe, branch, table).get(11L).questions())
                .as("the needed T1 the head missed is out of the Training Set, so the turn is not counted").isNull();
    }

    @Test
    void aTurnOfANodeWhoseCandidatesShareOnePromptIsAnsweredWhole() {
        NodeType table = NodeType.SCHEMA_LINKING;
        linkingTurn("wf-sl-6", 12L, "true", "false", "false");
        trainingSet.sample(universe, branch, "user1", table, 5);
        List<DecisionExampleDto> candidates = trainingSet.turn(universe, branch, table, "wf-sl-6");
        Long t1 = candidates.stream().filter(e -> "T1".equals(e.input().path("table").asText())).findFirst()
                .orElseThrow().id();

        int answered = trainingSet.answerTurn(universe, branch, table, "wf-sl-6", Set.of(t1));

        assertThat(answered).isEqualTo(3);
        assertThat(trainingSet.turn(universe, branch, table, "wf-sl-6"))
                .extracting(e -> e.input().path("table").asText(), DecisionExampleDto::answer)
                .containsExactlyInAnyOrder(tuple("T0", "false"), tuple("T1", "true"), tuple("T2", "false"));
        assertThatThrownBy(() -> trainingSet.answerTurn(universe, branch, table, "wf-sl-6", Set.of(-1L)))
                .as("a candidate of another turn").isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> trainingSet.answerTurn(universe, branch, NODE, "wf-sl-6", Set.of()))
                .as("a node that judges each item on its own").isInstanceOf(BusinessException.class);
    }

    /** 그 turn 의 후보 이름과 답을 번갈아 — 이름이 없는 후보는 그대로 둔다. */
    private void answer(NodeType node, String workflowId, String... tableAndAnswer) {
        Map<String, String> answers = new HashMap<>();
        for (int i = 0; i < tableAndAnswer.length; i += 2) {
            answers.put(tableAndAnswer[i], tableAndAnswer[i + 1]);
        }
        trainingSet.list(universe, branch, node, null, null, workflowId, 0, 50).items().stream()
                .filter(e -> answers.containsKey(e.input().path("table").asText()))
                .forEach(e -> trainingSet.update(universe, branch, e.id(),
                        JsonMappers.DEFAULT.createObjectNode().put("answer", answers.get(e.input().path("table").asText()))));
    }

    /** Schema Linking head 가 후보마다 고른 것과 함께 남은 turn. */
    private void linkingTurn(String workflowId, long headId, String... picks) {
        workflows.saveAndFlush(Workflow.builder().workflowId(workflowId).universeId(universe).userId("user1")
                .workflowStart(LocalDateTime.now()).build());
        ObjectNode turn = JsonMappers.DEFAULT.createObjectNode().put("question", "monthly sales");
        ArrayNode items = turn.putArray("items");
        for (int i = 0; i < picks.length; i++) {
            items.addObject().put("table", "T" + i).put("description", "d").put("verdict", picks[i])
                    .put("backend", "HEAD").put("headId", headId).put("headPick", picks[i]);
        }
        turnInputs.record(workflowId, NodeType.SCHEMA_LINKING, turn);
    }

    // 2026-11-26: description 을 고치고 다시 가져와도 이미 있는 예제를 건너뛰어, Training Run 이 옛 description 으로 학습했다
    private static DecisionTrainingSetService.Answered answered(String key, String table, String answer) {
        ObjectNode input = JsonMappers.DEFAULT.createObjectNode().put("question", "monthly sales").put("table", table)
                .put("description", "d");
        return new DecisionTrainingSetService.Answered(key, input, answer);
    }

    private void turn(String workflowId, long universeId, String... verdicts) {
        workflows.saveAndFlush(Workflow.builder().workflowId(workflowId).universeId(universeId).userId("user1")
                .workflowStart(LocalDateTime.now()).build());
        StringBuilder columns = new StringBuilder();
        for (int i = 0; i < verdicts.length; i++) {
            columns.append("- column: col_").append(i).append(", label from this turn: L").append(i).append("\n");
        }
        ObjectNode turn = JsonMappers.DEFAULT.createObjectNode();
        turn.put("columns", columns.toString().trim());
        turn.put("question", "monthly sales");
        turn.put("sql", "SELECT 1");
        turn.put("semanticReferences", "");
        ArrayNode items = turn.putArray("items");
        for (int i = 0; i < verdicts.length; i++) {
            items.addObject().put("column", "col_" + i).put("label", "L" + i).put("verdict", verdicts[i]);
        }
        turnInputs.record(workflowId, NODE, turn);
    }
}
