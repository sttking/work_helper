package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.eval.GlobalEvalSettingsService;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.dto.eval.EvalRunResultDto;
import com.daquv.quvi.dto.eval.EvalRunSummaryDto;
import com.daquv.quvi.entity.EvalSplit;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.EvalRunStatus;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.fixture.EvalCaseVersionFixtures;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.eval.AgentDrivenEvalRunService;
import com.daquv.quvi.service.eval.EvalCrudService;
import com.daquv.quvi.service.eval.EvalRunComparisonService;
import com.daquv.quvi.service.eval.EvalRunService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — where Eval tools are on, ReadEval shows a heldOut Eval Case only inside counts: its number is in
 * no verdict list, its question, SQL and reason are in no detail even when asked for by number, and each split gets
 * its own counts and success rate. Without the setting the read is what it was.
 *
 * Rule: TI-I98, TI-C22
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ReadEvalShowsHeldOutOnlyAsCountsTest {

    private static final Long UNIVERSE = 7L;
    private static final Long RUN_ID = 9L;
    private static final String HELD_OUT_QUESTION = "held-out question text";
    private static final String HELD_OUT_SQL = "SELECT held_out_pred";

    @Mock private EvalRunService evalRunService;
    @Mock private SettingService settingService;
    @Mock private EvalCaseRepository evalCaseRepository;
    @Mock private TextStoreService textStoreService;
    @Mock private GlobalEvalSettingsService evalExecutionService;
    @Mock private EvalRunComparisonService comparisonService;
    @Mock private AgentDrivenEvalRunService evalRuns;

    private final List<EvalCase> cases = List.of(
            EvalCase.builder().id(101).versionId(5L).displayNo(1).caseKey("k1").evalSplit(EvalSplit.TRAIN).build(),
            EvalCase.builder().id(102).versionId(5L).displayNo(2).caseKey("k2").evalSplit(EvalSplit.HELD_OUT).build(),
            EvalCase.builder().id(103).versionId(5L).displayNo(3).caseKey("k3").evalSplit(EvalSplit.TRAIN).build());
    private AgentState state;

    @BeforeEach
    void setUp() {
        state = new AgentState();
        state.setUserId("u1");
        state.setVersionId(5L);
        lenient().when(settingService.universeIdOf(any())).thenReturn(UNIVERSE);
        lenient().when(evalCaseRepository.findByVersionIdWithToolLimits(5L)).thenReturn(cases);
        lenient().when(evalCaseRepository.findAllByIdInWithToolLimits(any())).thenReturn(cases);
        Map<String, String> questions = new HashMap<>();
        questions.put("101", "train question one");
        questions.put("102", HELD_OUT_QUESTION);
        questions.put("103", "train question three");
        lenient().when(textStoreService.readBatch(eq(TextStoreEntityType.EVAL_CASE), anyList(), anyString()))
                .thenAnswer(i -> EvalCrudService.FIELD_INPUT_QUESTION.equals(i.getArgument(2))
                        ? questionsOf(i.getArgument(1), questions) : Map.of());
        List<EvalRunResultDto> results = List.of(result(101, true, "SELECT 1"), result(102, false, HELD_OUT_SQL),
                result(103, false, "SELECT 3"));
        lenient().when(evalRunService.getLatestResultsPerTestWithBaseline(any(), any(), any())).thenReturn(results);
        lenient().when(evalRunService.getResultsByIds(anyList(), any())).thenReturn(results);
        lenient().when(evalRunService.getRunResults(eq(RUN_ID), any())).thenReturn(results);
        lenient().when(evalRunService.getRun(RUN_ID)).thenReturn(EvalRun.builder().id(RUN_ID).universeId(UNIVERSE)
                .versionId(5L).startedAt(LocalDateTime.now()).status(EvalRunStatus.COMPLETED).totalCount(3)
                .passCount(1).failCount(2).build());
        lenient().when(evalRunService.getRunSummary(RUN_ID)).thenReturn(EvalRunSummaryDto.builder().id(RUN_ID).build());
    }

    @Test
    void latestStatus_showsHeldOutOnlyInCounts() throws Exception {
        JsonNode data = read(on(), Map.of("evalCaseIds", List.of(1, 2), "withQuestions", true));

        assertThat(numbers(data, "failed")).containsExactly(3);
        assertThat(data.path("counts").path("failed").asInt()).as("the overall counts still count it").isEqualTo(2);
        assertThat(data.path("splits").path("heldOut").path("counts").path("failed").asInt()).isEqualTo(1);
        assertThat(data.path("splits").path("heldOut").path("total").asInt()).isEqualTo(1);
        assertThat(data.path("splits").path("train").path("successRate").asDouble()).isEqualTo(50.0);
        assertThat(data.path("heldOutNotShown")).extracting(JsonNode::asInt).containsExactly(2);
        assertThat(data.path("details")).hasSize(1);
        assertThat(data.path("details").get(0).path("displayNo").asInt()).isEqualTo(1);
        assertThat(data.path("questions").has("2")).isFalse();
        assertThat(data.toString()).doesNotContain(HELD_OUT_QUESTION).doesNotContain(HELD_OUT_SQL);
    }

    @Test
    void runStatus_showsHeldOutOnlyInCounts() throws Exception {
        JsonNode data = read(on(), Map.of("runId", RUN_ID, "evalCaseIds", List.of(2)));

        assertThat(numbers(data, "failed")).containsExactly(3);
        assertThat(data.path("splits").path("heldOut").path("counts").path("failed").asInt()).isEqualTo(1);
        assertThat(data.path("details")).isEmpty();
        assertThat(data.toString()).doesNotContain(HELD_OUT_QUESTION).doesNotContain(HELD_OUT_SQL);
    }

    @Test
    void anAgentDrivenRunsCostSumsOnlyWhatWasDeclared() throws Exception {
        lenient().when(evalRuns.targetsOf(RUN_ID)).thenReturn(List.of(
                new AgentDrivenEvalRunService.Target(101, 1, EvalSplit.TRAIN), new AgentDrivenEvalRunService.Target(102, 2, EvalSplit.HELD_OUT),
                new AgentDrivenEvalRunService.Target(103, 3, EvalSplit.TRAIN)));
        List<EvalRunResultDto> results = List.of(
                costed(result(101, true, "SELECT 1"), 100L, 1_000L),
                costed(result(102, false, HELD_OUT_SQL), 40L, 400L),
                result(103, false, "SELECT 3"));
        lenient().when(evalRunService.getRunResults(eq(RUN_ID), any())).thenReturn(results);

        JsonNode cost = read(on(), Map.of("runId", RUN_ID)).path("splits").path("train").path("cost");

        assertThat(cost.path("cases").asInt()).isEqualTo(2);
        assertThat(cost.path("inputTokens").asLong()).isEqualTo(100L);
        assertThat(cost.path("inputTokensKnown").asInt()).isEqualTo(1);
        assertThat(cost.path("elapsedMs").asLong()).isEqualTo(1_000L);
        assertThat(cost.path("elapsedMsKnown").asInt()).isEqualTo(1);
    }

    @Test
    void withoutTheSettingTheReadIsAsItWas() throws Exception {
        JsonNode data = read(off(), Map.of("evalCaseIds", List.of(2)));

        assertThat(numbers(data, "failed")).containsExactly(2, 3);
        assertThat(data.has("splits")).isFalse();
        assertThat(data.has("heldOutNotShown")).isFalse();
        assertThat(data.path("details").get(0).path("displayNo").asInt()).isEqualTo(2);
    }

    private ReadEvalStatusHandler off() {
        return new ReadEvalStatusHandler(evalRunService, settingService, evalCaseRepository, textStoreService,
                EvalCaseVersionFixtures.oneVersion(5L, cases), evalExecutionService, comparisonService);
    }

    private ReadEvalStatusHandler on() {
        return off().withEvalSplits(new EvalReadings(evalRunService, evalCaseRepository, evalRuns));
    }

    private JsonNode read(ReadEvalStatusHandler handler, Map<String, Object> args) throws Exception {
        String response = whenSuccess("ReadEval", handler.execute(state, "ReadEval", args));
        return JsonMappers.DEFAULT.readTree(response).path("data");
    }

    private static Map<String, String> questionsOf(List<?> ids, Map<String, String> questions) {
        Map<String, String> out = new HashMap<>();
        for (Object id : ids) out.put((String) id, questions.get(id));
        return out;
    }

    private static EvalRunResultDto result(int evalCaseId, boolean passed, String predSql) {
        return EvalRunResultDto.builder().id((long) evalCaseId).runId(RUN_ID).evalCaseId(evalCaseId).overallPassed(passed)
                .resultPassed(passed).predSql(predSql).inputQuestion(evalCaseId == 102 ? HELD_OUT_QUESTION : "q" + evalCaseId)
                .origin(EvalRunResultDto.ORIGIN_CURRENT).build();
    }

    private static EvalRunResultDto costed(EvalRunResultDto dto, Long tokens, Long elapsedMs) {
        dto.setInputTokens(tokens);
        dto.setOutputTokens(tokens);
        dto.setTotalTimeMs(elapsedMs);
        return dto;
    }

    private static List<Integer> numbers(JsonNode data, String status) {
        List<Integer> out = new ArrayList<>();
        data.path("cases").path(status).forEach(n -> out.add(n.asInt()));
        return out;
    }
}
