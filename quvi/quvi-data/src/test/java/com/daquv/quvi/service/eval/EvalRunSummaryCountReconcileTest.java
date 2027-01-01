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
import org.springframework.data.domain.PageRequest;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-06-24 run 42: eval_run.pass_count/fail_count(실행 시점 in-memory
 *          집계)가 실제 persist 된 결과 행과 어긋나, list/summary 는 "fail 2" 인데
 *          detail(results)은 0건인 모순이 노출됨. 조회 카운트를 실제 결과 행에서 재계산함을 잠근다.
 *
 * <p>{@code getRunSummary}/{@code listRunSummaries} 가 stored 카운트가 아니라
 * quvi_eval_run_result 의 overall_passed 집계로 pass/fail 을 돌려주고, totalCount(스코프)는
 * 그대로 둠을 real H2 + JPQL 집계(aggregateCountsByRunIds)로 검증한다.
 */
class EvalRunSummaryCountReconcileTest extends BaseIntegrationTest {

    @Autowired private EvalRunRepository evalRunRepository;
    @Autowired private EvalRunResultRepository evalRunResultRepository;
    @Autowired private EvalRunService evalRunService;

    @Test
    void getRunSummary_recomputesCountsFromPersistedRows_notStoredAggregate() {
        // given: run 42 재현 — stored fail=2/total=2 인데 결과 행은 0건 persist
        Long runId = newRun(2, /*storedPass*/ 0, /*storedFail*/ 2);

        // when
        EvalRunSummaryDto dto = evalRunService.getRunSummary(runId);

        // then: pass/fail 은 실제 행(0건) 기준 0, totalCount(스코프)는 2 유지 → "2건 시도/0건 기록" 신호
        assertThat(dto.getPassCount()).isZero();
        assertThat(dto.getFailCount()).isZero();
        assertThat(dto.getTotalCount()).isEqualTo(2);
    }

    @Test
    void getRunSummary_countsReflectActualRows_evenWhenStoredCountsWrong() {
        // given: 결과 2건(1 PASS, 1 FAIL) persist, 그러나 stored 카운트는 일부러 틀리게(pass=2, fail=0)
        Long runId = newRun(2, /*storedPass*/ 2, /*storedFail*/ 0);
        saveResult(runId, 1, true);
        saveResult(runId, 2, false);

        // when
        EvalRunSummaryDto dto = evalRunService.getRunSummary(runId);

        // then: 실제 행 기준 pass=1/fail=1 로 재계산 (stored 2/0 무시)
        assertThat(dto.getPassCount()).isEqualTo(1);
        assertThat(dto.getFailCount()).isEqualTo(1);
        assertThat(dto.getTotalCount()).isEqualTo(2);
    }

    @Test
    void getRunSummary_pendingRow_isNeitherPassNorFail() {
        // given: overall_passed=NULL(pending/미판정) 1건
        Long runId = newRun(1, 0, 0);
        saveResult(runId, 1, null);

        // when
        EvalRunSummaryDto dto = evalRunService.getRunSummary(runId);

        // then: pass/fail 모두 0 (NULL 은 어느 쪽도 아님)
        assertThat(dto.getPassCount()).isZero();
        assertThat(dto.getFailCount()).isZero();
        assertThat(dto.getTotalCount()).isEqualTo(1);
    }

    @Test
    void listRunSummaries_recomputesPerRun() {
        // given: A(결과 1 PASS/1 FAIL, stored 0/0), B(결과 0건이지만 stored fail=3)
        Long a = newRun(2, 0, 0);
        saveResult(a, 1, true);
        saveResult(a, 2, false);
        Long b = newRun(3, 0, 3);

        // when
        Map<Long, EvalRunSummaryDto> byId = evalRunService
                // 스코프 미지정(null) — 이 테스트의 주제는 카운트 재집계라 run 을 전부 본다.
                .listRunSummaries(null, PageRequest.of(0, 50)).stream()
                .collect(Collectors.toMap(EvalRunSummaryDto::getId, d -> d));

        // then
        assertThat(byId.get(a).getPassCount()).isEqualTo(1);
        assertThat(byId.get(a).getFailCount()).isEqualTo(1);
        assertThat(byId.get(b).getPassCount()).isZero();
        assertThat(byId.get(b).getFailCount()).isZero();   // stored 3 무시, 실제 0건
        assertThat(byId.get(b).getTotalCount()).isEqualTo(3);
    }

    private Long newRun(int total, int storedPass, int storedFail) {
        return evalRunRepository.save(EvalRun.builder()
                .startedAt(LocalDateTime.now())
                .label("reconcile-test")
                // 평가 실행은 범위 단위다 — 이 테스트가 보는 것은 아니지만 축 없이는 태어나지 않는다.
                .universeId(1L)
                .totalCount(total).passCount(storedPass).failCount(storedFail)
                .status(EvalRunStatus.COMPLETED)
                .build()).getId();
    }

    /** overallPassed=null → pending/미판정 행 (pass/fail 어느 쪽도 아님). */
    private void saveResult(Long runId, Integer evalCaseId, Boolean overallPassed) {
        evalRunResultRepository.save(EvalRunResult.builder()
                .runId(runId).evalCaseId(evalCaseId).overallPassed(overallPassed).build());
    }
}
