package com.daquv.quvi.service.eval;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.EvalRunResult;
import com.daquv.quvi.entity.EvalRunStatus;
import com.daquv.quvi.repository.RunResultCount;
import com.daquv.quvi.repository.EvalRunRepository;
import com.daquv.quvi.repository.EvalRunResultRepository;
import com.daquv.quvi.service.TextStoreService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 끝난 run 에는 판정이 비어 있는(overall_passed IS NULL) 결과 행이 남지 않는다.
 * 판정 없이 남은 행은 run 이 마감될 때 FAIL 로 확정된다.
 *
 * <p>run 의 마감 메서드({@code EvalRunService#markCancelledIfRunning} 등)는 {@code REQUIRES_NEW} 라 새 트랜잭션이 테스트가 아직
 * 커밋하지 않은 픽스처를 못 본다. 모든 마감 길이 부르는 상태 기계({@code EvalRunLifecycle})의 확정 규칙을 바로 부른다.
 *
 * Rule: TI-I51, TI-I60
 */
class EvalRunPendingFinalizationTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 99301L;

    @Autowired private EvalRunRepository evalRunRepository;
    @Autowired private EvalRunResultRepository evalRunResultRepository;
    @Autowired private TextStoreService textStoreService;
    @Autowired private InstanceIdProvider instanceIdProvider;

    private EvalRunLifecycle lifecycle;

    @BeforeEach
    void setUp() {
        lifecycle = new EvalRunLifecycle(evalRunRepository, evalRunResultRepository, textStoreService,
                instanceIdProvider, Clock.systemDefaultZone());
    }

    @Test
    void finishing_confirmsPendingRowsAsFail_andCountsThem() {
        // given: pass 1 / fail 1 / 되물음 대기 2 인 run
        Long runId = newRun(EvalRunStatus.RUNNING);
        newResult(runId, 1, true, null);
        newResult(runId, 2, false, null);
        Long pendingA = newResult(runId, 3, null, null);
        Long pendingB = newResult(runId, 4, null, null);

        // when: run 마감
        int confirmed = lifecycle.confirmPendingAsFailed(runId);

        // then: 미판정 행이 사라진다
        assertThat(confirmed).isEqualTo(2);
        assertThat(evalRunResultRepository.countByRunIdAndOverallPassedIsNull(runId)).isZero();
        assertThat(reload(pendingA).getOverallPassed()).isFalse();
        assertThat(reload(pendingB).getOverallPassed()).isFalse();

        // and: 3축은 측정하지 못한 것이므로 그대로 비어 있다
        assertThat(reload(pendingA).getResultPassed()).isNull();
        assertThat(reload(pendingA).getTimePassed()).isNull();
        assertThat(reload(pendingA).getTrajectoryPassed()).isNull();

        // and: 확정분이 정답률 분모에 들어온다 (pass 1 / fail 3) — 이력이 읽는 그 집계로 확인한다
        RunResultCount counts = aggregate(runId);
        assertThat(counts.getPassCount()).isEqualTo(1L);
        assertThat(counts.getFailCount()).isEqualTo(3L);
    }

    @Test
    void confirming_preservesExistingReason() {
        // given: 이미 더 구체적인 진단이 적힌 pending 행
        Long runId = newRun(EvalRunStatus.RUNNING);
        Long withReason = newResult(runId, 1, null, "NL2SQL 실행이 제한 시간(60000ms)을 초과했습니다");
        Long withoutReason = newResult(runId, 2, null, null);

        // when
        lifecycle.confirmPendingAsFailed(runId);

        // then: 먼저 기록된 사유는 덮이지 않고, 비어 있던 쪽만 채워진다
        assertThat(reload(withReason).getErrorMessage())
                .isEqualTo("NL2SQL 실행이 제한 시간(60000ms)을 초과했습니다");
        assertThat(reload(withoutReason).getErrorMessage())
                .isEqualTo(EvalRunLifecycle.UNANSWERED_RE_QUESTION_REASON);
    }

    private Long newRun(EvalRunStatus status) {
        return evalRunRepository.save(EvalRun.builder()
                .startedAt(LocalDateTime.now())
                .universeId(UNIVERSE)
                .label("pending-finalization-test")
                .totalCount(0).passCount(0).failCount(0)
                .status(status)
                .build()).getId();
    }

    private Long newResult(Long runId, Integer evalCaseId, Boolean overallPassed, String errorMessage) {
        return evalRunResultRepository.save(EvalRunResult.builder()
                .runId(runId)
                .evalCaseId(evalCaseId)
                .overallPassed(overallPassed)
                .errorMessage(errorMessage)
                .build()).getId();
    }

    private RunResultCount aggregate(Long runId) {
        List<RunResultCount> counts = evalRunResultRepository.aggregateCountsByRunIds(List.of(runId));
        assertThat(counts).hasSize(1);
        return counts.get(0);
    }

    private EvalRunResult reload(Long resultId) {
        return evalRunResultRepository.findById(resultId).orElseThrow();
    }
}
