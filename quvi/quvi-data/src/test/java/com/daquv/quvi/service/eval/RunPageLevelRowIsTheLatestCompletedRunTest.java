package com.daquv.quvi.service.eval;

import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.EvalRunResult;
import com.daquv.quvi.entity.EvalRunStatus;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.repository.EvalRunRepository;
import com.daquv.quvi.repository.EvalRunResultRepository;
import com.daquv.quvi.service.eval.EffortPresetVerdictService.PresetRow;
import com.daquv.quvi.service.eval.EffortPresetVerdictService.Table;
import com.daquv.quvi.service.eval.EffortPresetVerdictService.Verdict;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — run 화면의 단계 판정 표는 단계마다 그 version 의 그 단계 가장 최근 완료 run 을 보인다. 보고 있는 run 이
 * 그 단계로 돌았어도 아직 돌고 있거나 더 최근 완료 run 이 있으면 그 줄을 차지하지 않으므로, 완료 안 된 run 은 단계 판정을 받지
 * 않는다.
 *
 * Rule: TI-I94
 */
class RunPageLevelRowIsTheLatestCompletedRunTest {

    private static final long UNIVERSE = 1L;
    private static final long VERSION = 10L;
    private static final int CASE_ID = 7;

    private final EvalRunRepository runs = mock(EvalRunRepository.class);
    private final EvalRunResultRepository results = mock(EvalRunResultRepository.class);
    private final EvalCaseRepository cases = mock(EvalCaseRepository.class);
    private final EvalRunService evalRunService = mock(EvalRunService.class);
    private final EffortPresetVerdictService service =
            new EffortPresetVerdictService(runs, results, cases, evalRunService);

    private EvalRun run(long id, EvalRunStatus status) {
        EvalRun r = EvalRun.builder().id(id).universeId(UNIVERSE).versionId(VERSION).status(status).build();
        r.setEffortPreset("low");
        when(evalRunService.getRun(id)).thenReturn(r);
        when(evalRunService.effortPresetOf(id)).thenReturn("low");
        return r;
    }

    private void latestCompletedOnLow(EvalRun completed) {
        when(runs.findFirstByUniverseIdAndVersionIdAndStatusAndEffortPresetOrderByIdDesc(
                anyLong(), anyLong(), any(), anyString())).thenReturn(Optional.empty());
        when(runs.findFirstByUniverseIdAndVersionIdAndStatusAndEffortPresetOrderByIdDesc(
                UNIVERSE, VERSION, EvalRunStatus.COMPLETED, "low")).thenReturn(Optional.of(completed));
    }

    private void oneLowCase(long runId, Boolean overallPassed) {
        when(results.findByRunIdOrderByIdAsc(eq(runId))).thenReturn(List.of(
                EvalRunResult.builder().evalCaseId(CASE_ID).overallPassed(overallPassed).build()));
    }

    private static PresetRow rowOf(Table table, String preset) {
        return table.rows().stream().filter(r -> r.preset().equals(preset)).findFirst().orElseThrow();
    }

    @Test
    void aRunningRun_doesNotTakeItsLevelRow() {
        EvalRun completed = run(5L, EvalRunStatus.COMPLETED);
        run(9L, EvalRunStatus.RUNNING);
        latestCompletedOnLow(completed);
        when(cases.findAllById(any())).thenReturn(List.of(
                EvalCase.builder().id(CASE_ID).displayNo(1).passLevel("low").build()));
        oneLowCase(5L, true);
        oneLowCase(9L, null);

        Table table = service.tableFor(9L);

        assertThat(table.runPreset()).isEqualTo("low");
        PresetRow low = rowOf(table, "low");
        assertThat(low.runId()).isEqualTo(5L);
        assertThat(low.verdict()).isEqualTo(Verdict.PASS);
    }

    @Test
    void anOlderCompletedRun_yieldsItsLevelRowToTheLatest() {
        run(3L, EvalRunStatus.COMPLETED);
        EvalRun latest = run(5L, EvalRunStatus.COMPLETED);
        latestCompletedOnLow(latest);
        when(cases.findAllById(any())).thenReturn(List.of(
                EvalCase.builder().id(CASE_ID).displayNo(1).passLevel("low").build()));
        oneLowCase(3L, false);
        oneLowCase(5L, true);

        PresetRow low = rowOf(service.tableFor(3L), "low");

        assertThat(low.runId()).isEqualTo(5L);
        assertThat(low.verdict()).isEqualTo(Verdict.PASS);
    }

    @Test
    void aLevelWithNoCompletedRun_hasNoRunAndNoVerdict() {
        run(9L, EvalRunStatus.ERROR);
        when(runs.findFirstByUniverseIdAndVersionIdAndStatusAndEffortPresetOrderByIdDesc(
                anyLong(), anyLong(), any(), anyString())).thenReturn(Optional.empty());
        oneLowCase(9L, null);

        PresetRow low = rowOf(service.tableFor(9L), "low");

        assertThat(low.runId()).isNull();
        assertThat(low.verdict()).isNull();
    }
}
