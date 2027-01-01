package com.daquv.quvi.service.eval;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.EvalRunStatus;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.repository.EvalRunRepository;

/**
 * Purpose: invariant — run 을 닫는 길(취소·마감)은 상태와 끝난 시각만 쓴다: run 이 시작할 때 따로 적은 시작 위치와 설정 version 은
 * 닫힌 뒤에도 그대로이고, 취소는 아직 도는 run 만 닫는다.
 *
 * <p>run·기록은 각자의 트랜잭션에서 커밋된다 — 테스트-관리 트랜잭션을 끄고, 만든 run 은 끝나면 지운다.
 *
 * Rule: TI-I89
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestPropertySource(properties = TestDatabases.OWN + TestDatabases.ROLLBACK_OFF + TestDatabases.OPTIONS)
class EvalRunCloseKeepsTheStartRecordTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 970102L;
    private static final Long SETTINGS_VERSION = 9L;

    @Autowired private EvalRunService evalRunService;
    @Autowired private EvalRunRepository evalRunRepository;

    private final List<Long> started = new ArrayList<>();

    @AfterEach
    void clean() {
        started.forEach(evalRunService::deleteRun);
    }

    @Test
    void cancellingAndFinishingLeaveWhereTheRunStartedAndItsSettingsVersion() {
        Long cancelledId = startedWithItsRecord();

        assertThat(evalRunService.markCancelledIfRunning(cancelledId)).isTrue();
        assertThat(evalRunService.markCancelledIfRunning(cancelledId)).as("이미 닫힌 run 은 다시 취소되지 않는다").isFalse();
        EvalRun cancelled = evalRunRepository.findById(cancelledId).orElseThrow();
        assertThat(cancelled.getStatus()).isEqualTo(EvalRunStatus.CANCELLED);
        assertThat(cancelled.getFinishedAt()).isNotNull();
        assertRecordKept(cancelled);

        // 대상 0건인 run 은 맡은 답이 없어도 곧 모든 답이 판정된 것이다 — 마감 길은 케이스의 답이 마지막으로 닿는 그 길이다.
        Long finishedId = startedWithItsRecord();

        assertThat(evalRunService.finishWhenEveryAnswerIsJudged(finishedId, 0)).isTrue();

        EvalRun finished = evalRunRepository.findById(finishedId).orElseThrow();
        assertThat(finished.getStatus()).isEqualTo(EvalRunStatus.COMPLETED);
        assertRecordKept(finished);
    }

    private Long startedWithItsRecord() {
        Long runId = evalRunService.startRun("tester", UNIVERSE, null, "label", 1, null, null).getId();
        started.add(runId);
        evalRunRepository.fillStartedOn(runId, "MAIN_COMMIT", null, null, null, 5L, 1, "main");
        evalRunRepository.fillSettingsVersionId(List.of(runId), SETTINGS_VERSION);
        return runId;
    }

    private static void assertRecordKept(EvalRun run) {
        assertThat(run.getStartedOnKind()).isEqualTo("MAIN_COMMIT");
        assertThat(run.getStartedOnBaseVersionId()).isEqualTo(5L);
        assertThat(run.getSettingsVersionId()).isEqualTo(SETTINGS_VERSION);
    }
}
