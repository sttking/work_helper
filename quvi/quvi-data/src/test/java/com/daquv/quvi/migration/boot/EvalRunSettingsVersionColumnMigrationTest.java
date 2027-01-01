package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.EvalRunStatus;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.repository.EvalRunRepository;
import com.daquv.quvi.service.TextStoreService;

import jakarta.persistence.EntityManager;

/**
 * Purpose: invariant — Eval Run 이 가리키는 설정 version 이 text_store 칸에서 run 행의 컬럼으로 옮겨질 때, 배포에 저장돼 있던
 * 가리킴이 기동 한 번으로 같은 version 을 가리키고(칸이 없던 run 은 기록 없음 그대로), 옛 칸은 남지 않으며, 새 코드가 먼저 쓴 컬럼
 * 값은 덮이지 않고, 끝 표시가 선 뒤에는 다시 읽지 않는다.
 *
 * Rule: DL-A2
 */
class EvalRunSettingsVersionColumnMigrationTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 990_062L;
    private static final String FIELD = EvalRunSettingsVersionColumnMigration.SETTINGS_VERSION_FIELD;

    @Autowired private EvalRunSettingsVersionColumnMigration migration;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private EvalRunRepository evalRunRepository;
    @Autowired private EntityManager entityManager;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(EvalRunSettingsVersionColumnMigration.MARKER_ID);
    }

    @Test
    void storedPointersLandInTheColumnAndTheOldFieldIsGone() {
        Long pointing = newRun();
        Long plain = newRun();
        Long broken = newRun();
        old(pointing, "31");
        old(broken, "not-a-version");

        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        assertThat(row(pointing).getSettingsVersionId()).isEqualTo(31L);
        assertThat(row(plain).getSettingsVersionId()).isNull();
        assertThat(row(broken).getSettingsVersionId()).isNull();
        assertThat(textStoreService.read(TextStoreEntityType.EVAL_RUN, String.valueOf(pointing), FIELD)).isNull();
        assertThat(textStoreService.read(TextStoreEntityType.EVAL_RUN, String.valueOf(broken), FIELD)).isNull();
        assertThat(startupCorrections.existsById(EvalRunSettingsVersionColumnMigration.MARKER_ID)).isTrue();
    }

    @Test
    void aColumnTheNewCodeAlreadyWroteIsKeptAndAFinishedRunReadsNothing() {
        Long written = newRun();
        Long later = newRun();
        EvalRun run = row(written);
        run.setSettingsVersionId(7L);
        evalRunRepository.saveAndFlush(run);
        old(written, "31");

        migration.run(null);
        old(later, "31");
        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        assertThat(row(written).getSettingsVersionId()).isEqualTo(7L);
        assertThat(row(later).getSettingsVersionId()).isNull();
    }

    private EvalRun row(Long id) {
        return evalRunRepository.findById(id).orElseThrow();
    }

    private Long newRun() {
        return evalRunRepository.saveAndFlush(EvalRun.builder().universeId(UNIVERSE)
                .startedAt(LocalDateTime.now()).status(EvalRunStatus.COMPLETED)
                .totalCount(1).passCount(1).failCount(0).build()).getId();
    }

    private void old(Long runId, String value) {
        textStoreService.write(TextStoreEntityType.EVAL_RUN, String.valueOf(runId), FIELD, value);
    }
}
