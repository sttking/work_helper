package com.daquv.quvi.service.eval;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.EvalRunResult;
import com.daquv.quvi.entity.EvalRunStatus;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.EvalRunRepository;
import com.daquv.quvi.repository.EvalRunResultRepository;
import com.daquv.quvi.repository.EvalRunResultToolCallRepository;
import com.daquv.quvi.repository.EvalRunResultToolCallStepRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.atrest.StoredValueCipher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — Eval Run retention 은 기준 시각에서 보존일수를 뺀 시각보다 먼저 시작한 run 만 지운다.
 * 꼭 보존일수만큼 지난 run 은 남고, RUNNING run 과 다른 Universe 의 run 은 아무리 오래돼도 남는다. 지운 run 의 결과
 * 행도 함께 사라진다. 1 미만으로 저장된 보존일수·보존개수는 기본값으로 읽혀 이력을 비우지 않는다. 지우면 되돌릴 수 없는
 * 경로라 시계를 고정해 경계를 잰다.
 */
class RetentionCleanupBoundaryTest extends BaseIntegrationTest {

    private static final long UNIVERSE = 9_501L;
    private static final long OTHER_UNIVERSE = 9_502L;
    private static final int DAYS = 30;
    private static final LocalDateTime NOW = LocalDateTime.of(2031, 3, 15, 10, 0);

    @Autowired private EvalRunRepository evalRunRepository;
    @Autowired private EvalRunResultRepository evalRunResultRepository;
    @Autowired private EvalRunResultToolCallRepository toolCallRepository;
    @Autowired private EvalRunResultToolCallStepRepository toolCallStepRepository;
    @Autowired private TextStoreService textStoreService;
    @Autowired private LayerVersionRepository layerVersionRepository;
    @Autowired private EvalCaseVersionService evalCaseVersionService;
    @Autowired private StoredValueCipher storedValueCipher;
    @Autowired private InstanceIdProvider instanceIdProvider;

    private EvalRunService service;

    @BeforeEach
    void setUp() {
        ZoneId zone = ZoneId.systemDefault();
        Clock fixed = Clock.fixed(NOW.atZone(zone).toInstant(), zone);
        service = new EvalRunService(evalRunRepository, evalRunResultRepository, toolCallRepository,
                toolCallStepRepository, textStoreService, layerVersionRepository, evalCaseVersionService,
                storedValueCipher, instanceIdProvider, 200, fixed);
    }

    @Test
    void deletesOnlyFinishedRunsOfThisUniverseStartedBeforeTheCutoff() {
        Long exactlyDaysOld = newRun(UNIVERSE, EvalRunStatus.COMPLETED, NOW.minusDays(DAYS));
        Long justPastCutoff = newRun(UNIVERSE, EvalRunStatus.COMPLETED, NOW.minusDays(DAYS).minusMinutes(1));
        Long dayPastCutoff = newRun(UNIVERSE, EvalRunStatus.ERROR, NOW.minusDays(DAYS + 1));
        Long oldRunning = newRun(UNIVERSE, EvalRunStatus.RUNNING, NOW.minusDays(DAYS + 1));
        Long otherUniverseOld = newRun(OTHER_UNIVERSE, EvalRunStatus.COMPLETED, NOW.minusDays(DAYS + 1));
        Long recent = newRun(UNIVERSE, EvalRunStatus.COMPLETED, NOW.minusDays(1));
        evalRunResultRepository.save(EvalRunResult.builder().runId(justPastCutoff).evalCaseId(1).build());

        service.retentionCleanup(setting(DAYS, 100), UNIVERSE);

        assertThat(evalRunRepository.existsById(exactlyDaysOld)).isTrue();
        assertThat(evalRunRepository.existsById(justPastCutoff)).isFalse();
        assertThat(evalRunRepository.existsById(dayPastCutoff)).isFalse();
        assertThat(evalRunRepository.existsById(oldRunning)).isTrue();
        assertThat(evalRunRepository.existsById(otherUniverseOld)).isTrue();
        assertThat(evalRunRepository.existsById(recent)).isTrue();
        assertThat(evalRunResultRepository.findByRunIdOrderByIdAsc(justPastCutoff)).isEmpty();
    }

    @Test
    void aStoredRetentionBelowOneFallsBackToTheDefaultInsteadOfWipingTheHistory() {
        Long justFinished = newRun(UNIVERSE, EvalRunStatus.COMPLETED, NOW);
        Long weekOld = newRun(UNIVERSE, EvalRunStatus.COMPLETED, NOW.minusDays(7));

        service.retentionCleanup(setting(0, 0), UNIVERSE);
        service.retentionCleanup(setting(-1, -1), UNIVERSE);

        assertThat(evalRunRepository.existsById(justFinished)).isTrue();
        assertThat(evalRunRepository.existsById(weekOld)).isTrue();
    }

    @Test
    void runStampsComeFromTheSameClockAsTheCutoff() {
        EvalRun run = service.startRun("user1", UNIVERSE, 1L, "clock", 1, null, null);
        assertThat(run.getStartedAt()).isEqualTo(NOW);

        service.markCancelledIfRunning(run.getId());
        assertThat(evalRunRepository.findById(run.getId()).orElseThrow().getFinishedAt()).isEqualTo(NOW);
    }

    private static Setting setting(int days, int maxRuns) {
        return Setting.builder().evalRetentionDays(days).evalRetentionMaxRuns(maxRuns).build();
    }

    private Long newRun(long universeId, EvalRunStatus status, LocalDateTime startedAt) {
        return evalRunRepository.save(EvalRun.builder()
                .startedAt(startedAt)
                .label("retention-boundary")
                .universeId(universeId)
                .versionId(1L)
                .totalCount(1).passCount(0).failCount(0)
                .status(status)
                .build()).getId();
    }
}
