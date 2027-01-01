package com.daquv.quvi.service.queryguard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.repository.QueryGuardRunRepository;
import com.daquv.quvi.repository.QueryGuardSchedulerLockRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.entity.QueryGuardRun;
import com.daquv.quvi.entity.QueryGuardRunStatus;

/**
 * Purpose: incident — 2026-08-05. 여러 밤에 걸쳐 재개되는 cycle 에서, 한 번 PAUSED/FAILED 로 닫혔다가
 * 다음 밤에 SUCCESS 로 끝낸 단계가 "미완"으로 남아 재개될 때마다 고객 DB 재실측이 통째로 반복되던 건
 * (재검증·candidate 승격은 DbSource 당 최대 100건 실행이다).
 *
 * <p>잠그는 주장: 한 단계의 완료 여부는 <b>마지막 시도</b>가 정한다 — 앞선 시도의 PAUSED/FAILED 는
 * 뒤이은 SUCCESS 가 대체한다.</p>
 */
@ExtendWith(MockitoExtension.class)
class QueryGuardResumeStepSkipTest {

    private static final String RUN_ID = "run-multi-night";

    @Mock
    private QueryGuardRunRepository repository;

    @Mock
    private TextStoreService textStoreService;

    @Mock
    private QueryGuardSchedulerLockRepository schedulerLockRepository;

    @Mock
    private InstanceIdProvider instanceIdProvider;

    @Mock
    private QueryGuardLiveCycleRegistry liveCycleRegistry;

    @InjectMocks
    private QueryGuardRunService service;

    /** startedAt 은 호출 순서대로 증가시킨다 — repository 계약이 그 순서로 낸다. */
    private QueryGuardRun attempt(String stepName, QueryGuardRunStatus status, int minutesAgo) {
        return QueryGuardRun.builder()
                .runId(RUN_ID).stepName(stepName)
                .startedAt(LocalDateTime.now().minusMinutes(minutesAgo))
                .status(status).build();
    }

    @Test
    @DisplayName("창에 걸려 PAUSED 였다가 다음 밤에 SUCCESS 로 끝낸 단계는 재개 시 skip 된다")
    void pausedThenSucceededStepIsSkippedOnResume() {
        when(repository.findByRunIdOrderByStartedAtAsc(RUN_ID)).thenReturn(List.of(
                attempt("cycle", QueryGuardRunStatus.RUNNING, 500),
                attempt("revalidate", QueryGuardRunStatus.PAUSED, 400),
                attempt("revalidate", QueryGuardRunStatus.SUCCESS, 300),
                attempt("promote_candidate", QueryGuardRunStatus.PAUSED, 200)));

        assertThat(service.findFullySucceededSteps(RUN_ID))
                .contains("revalidate")
                .doesNotContain("promote_candidate");
    }

    @Test
    @DisplayName("마지막 시도가 SUCCESS 가 아니면 완료가 아니다 — 성공 이력이 있어도 다시 돈다")
    void succeededThenFailedStepIsNotComplete() {
        when(repository.findByRunIdOrderByStartedAtAsc(RUN_ID)).thenReturn(List.of(
                attempt("resync_pool", QueryGuardRunStatus.SUCCESS, 300),
                attempt("resync_pool", QueryGuardRunStatus.FAILED, 100)));

        assertThat(service.findFullySucceededSteps(RUN_ID)).doesNotContain("resync_pool");
    }

}
