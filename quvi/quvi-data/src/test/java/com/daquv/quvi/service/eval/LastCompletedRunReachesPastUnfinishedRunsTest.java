package com.daquv.quvi.service.eval;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.eval.EvalRunSummaryDto;
import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.EvalRunResult;
import com.daquv.quvi.entity.EvalRunStatus;
import com.daquv.quvi.repository.EvalRunRepository;
import com.daquv.quvi.repository.EvalRunResultRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 빈 Session 의 Eval 카드가 읽는 "마지막으로 끝난 Eval Run" 은 그 Universe 에서 어느 Branch 든
 * 가장 늦게 시작한 완료 run 이다. 그 뒤에 돌거나 멈춘 run 이 몇 개 쌓여도 그 run 과 그 Fail 수를 돌려준다.
 *

 */
class LastCompletedRunReachesPastUnfinishedRunsTest extends BaseIntegrationTest {

    private static final long UNIVERSE = 9_401L;
    private static final long OTHER_UNIVERSE = 9_402L;

    @Autowired private EvalRunRepository evalRunRepository;
    @Autowired private EvalRunResultRepository evalRunResultRepository;
    @Autowired private EvalRunService evalRunService;

    @Test
    void completedRunBehindManyUnfinishedRunsIsStillTheLastResult() {
        LocalDateTime t = LocalDateTime.of(2026, 11, 1, 9, 0);
        newRun(UNIVERSE, 10L, EvalRunStatus.COMPLETED, t.minusDays(1));
        Long last = newRun(UNIVERSE, 11L, EvalRunStatus.COMPLETED, t);
        saveResult(last, 1, false);
        saveResult(last, 2, false);
        saveResult(last, 3, true);
        // 다른 Branch 들에서 멈추거나 오류 난, 그리고 아직 도는 run — 최근 몇 개 창을 넉넉히 채운다.
        for (int i = 1; i <= 8; i++) {
            EvalRunStatus status = i % 3 == 0 ? EvalRunStatus.RUNNING
                    : i % 3 == 1 ? EvalRunStatus.CANCELLED : EvalRunStatus.ERROR;
            newRun(UNIVERSE, 20L + i, status, t.plusHours(i));
        }
        newRun(OTHER_UNIVERSE, 30L, EvalRunStatus.COMPLETED, t.plusDays(1));

        Optional<EvalRunSummaryDto> found = evalRunService.lastCompletedRunSummary(UNIVERSE);

        assertThat(found).isPresent();
        assertThat(found.get().getId()).isEqualTo(last);
        assertThat(found.get().getFailCount()).isEqualTo(2);
    }

    @Test
    void universeWithoutCompletedRunHasNoLastResult() {
        newRun(UNIVERSE, 10L, EvalRunStatus.CANCELLED, LocalDateTime.of(2026, 11, 1, 9, 0));

        assertThat(evalRunService.lastCompletedRunSummary(UNIVERSE)).isEmpty();
    }

    private Long newRun(long universeId, Long versionId, EvalRunStatus status, LocalDateTime startedAt) {
        return evalRunRepository.save(EvalRun.builder()
                .startedAt(startedAt)
                .label("last-completed-test")
                .universeId(universeId)
                .versionId(versionId)
                .totalCount(3).passCount(0).failCount(0)
                .status(status)
                .build()).getId();
    }

    private void saveResult(Long runId, Integer evalCaseId, Boolean overallPassed) {
        evalRunResultRepository.save(EvalRunResult.builder()
                .runId(runId).evalCaseId(evalCaseId).overallPassed(overallPassed).build());
    }
}
