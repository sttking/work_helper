package com.daquv.quvi.agent.tool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.agent.tool.EvalResultShape.Outcome;
import com.daquv.quvi.dto.eval.EvalRunConditionDto;
import com.daquv.quvi.entity.EvalSplit;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.EvalRunResult;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.eval.AgentDrivenEvalRunService;
import com.daquv.quvi.service.eval.EvalRunService;

/**
 * Purpose: property — a split's noise is the population standard deviation, minimum and maximum of its success rate over
 * at most five completed runs on the Version with the same conditions and cases; a change of at most twice that
 * deviation is within the noise; with fewer than two such runs it is unknown and the response says to repeat the run.
 * A run with other conditions or other cases is not part of the noise.
 *
 * Rule: TI-I103
 */
class ADifferenceWithinTheNoiseIsNotAnImprovementTest {

    private static final Long UNIVERSE = 3L;
    private static final Long VERSION = 7L;
    private static final List<Integer> CASES = List.of(101, 102, 103, 104, 105);

    private final EvalRunService runs = mock(EvalRunService.class);
    private final EvalCaseRepository evalCases = mock(EvalCaseRepository.class);
    private final AgentDrivenEvalRunService evalRuns = mock(AgentDrivenEvalRunService.class);
    private final Map<Long, List<EvalRunResult>> resultsOf = new HashMap<>();
    private final Map<Long, EvalRunConditionDto> conditionsOf = new HashMap<>();
    private final List<EvalRun> completed = new ArrayList<>();
    private EvalReadings readings;

    @BeforeEach
    void setUp() {
        readings = new EvalReadings(runs, evalCases, evalRuns);
        List<EvalCase> rows = new ArrayList<>();
        for (Integer id : CASES) {
            rows.add(EvalCase.builder().id(id).displayNo(id - 100).evalSplit(EvalSplit.TRAIN).build());
        }
        when(evalCases.findAllByIdInWithToolLimits(any())).thenReturn(rows);
        when(evalRuns.targetsOf(any())).thenReturn(List.of());
        when(runs.getResults(any())).thenAnswer(i -> resultsOf.getOrDefault((Long) i.getArgument(0), List.of()));
        when(runs.recentCompletedOn(eq(UNIVERSE), eq(VERSION), anyInt())).thenAnswer(i -> completed);
        when(runs.readRunConditions(anyList())).thenAnswer(i -> {
            Map<Long, EvalRunConditionDto> out = new HashMap<>();
            for (Object id : (List<?>) i.getArgument(0)) {
                EvalRunConditionDto c = conditionsOf.get((Long) id);
                if (c != null) out.put((Long) id, c);
            }
            return out;
        });
    }

    @Test
    void theStatisticsAreThePopulationsOverTheRates() {
        EvalReadings.Noise n = EvalReadings.noise(List.of(60.0, 80.0, 70.0, 70.0));

        assertThat(n.runs()).isEqualTo(4);
        assertThat(n.min()).isEqualTo(60.0);
        assertThat(n.max()).isEqualTo(80.0);
        assertThat(n.stdev()).isEqualTo(7.1);
    }

    @Test
    void aChangeOfAtMostTwoDeviationsIsWithinTheNoise() {
        // 같은 조건의 끝난 run 넷: train 정답률 60·80·60·80 → 표준편차 10. 직전 run 대비 +20 은 잡음 안, 이번 run 은 80.
        EvalRun now = completedRun(14L, 4, model("a"));
        completedRun(13L, 3, model("a"));
        completedRun(12L, 4, model("a"));
        completedRun(11L, 3, model("a"));
        EvalRun previous = run(10L, 3, model("a"));

        Map<String, Object> vs = readings.versus(now, previous.getId(), outcomes(), splits(), Map.of());

        Map<?, ?> train = (Map<?, ?>) vs.get("train");
        assertThat(((Map<?, ?>) train.get("successRate")).get("delta")).isEqualTo(20.0);
        assertThat(((Map<?, ?>) train.get("noise")).get("stdev")).isEqualTo(10.0);
        assertThat(train.get("withinNoise")).isEqualTo(true);
    }

    @Test
    void aChangeBeyondTwoDeviationsIsNot() {
        EvalRun now = completedRun(14L, 5, model("a"));
        completedRun(13L, 5, model("a"));
        completedRun(12L, 4, model("a"));
        EvalRun previous = run(10L, 2, model("a"));

        Map<String, Object> vs = readings.versus(now, previous.getId(), outcomes(), splits(), Map.of());

        assertThat(((Map<?, ?>) vs.get("train")).get("withinNoise")).isEqualTo(false);
    }

    @Test
    void runsUnderOtherConditionsOrCasesAreNotPartOfTheNoise_andTooFewIsUnknown() {
        EvalRun now = completedRun(14L, 4, model("a"));
        completedRun(13L, 2, model("b"));
        EvalRun otherCases = completedRun(12L, 1, model("a"));
        resultsOf.put(otherCases.getId(), resultsOf.get(otherCases.getId()).subList(0, 4));
        EvalRun previous = run(10L, 3, model("a"));

        Map<String, Object> vs = readings.versus(now, previous.getId(), outcomes(), splits(), Map.of());

        Map<?, ?> train = (Map<?, ?>) vs.get("train");
        assertThat(((Map<?, ?>) train.get("noise")).get("runs")).isEqualTo(1);
        assertThat(train.get("withinNoise")).isNull();
        assertThat(vs.get("noiseNote")).isEqualTo(EvalReadings.NOISE_UNKNOWN);
    }

    private EvalRun completedRun(Long id, int passed, EvalRunConditionDto condition) {
        EvalRun run = run(id, passed, condition);
        completed.add(run);
        return run;
    }

    private EvalRun run(Long id, int passed, EvalRunConditionDto condition) {
        EvalRun run = EvalRun.builder().id(id).universeId(UNIVERSE).versionId(VERSION).build();
        List<EvalRunResult> rows = new ArrayList<>();
        for (int i = 0; i < CASES.size(); i++) {
            rows.add(EvalRunResult.builder().runId(id).evalCaseId(CASES.get(i)).overallPassed(i < passed).build());
        }
        resultsOf.put(id, rows);
        conditionsOf.put(id, condition);
        return run;
    }

    private static EvalRunConditionDto model(String name) {
        return EvalRunConditionDto.builder().llmModelName(name).build();
    }

    private static List<Outcome> outcomes() {
        return List.of();
    }

    private static Map<Integer, EvalSplit> splits() {
        return Map.of();
    }
}
