package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.EvalRunResult;
import com.daquv.quvi.entity.EvalRunStatus;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.repository.EvalRunRepository;
import com.daquv.quvi.repository.EvalRunResultRepository;
import com.daquv.quvi.service.TextStoreService;

import jakarta.persistence.EntityManager;

/**
 * Purpose: invariant — Eval Run 결과의 Eval Profile 이름과 Masking 재료 필요 표시가 text_store 칸에서 결과 행의 컬럼으로 옮겨질
 * 때, 배포에 저장돼 있던 값이 기동 한 번으로 같은 뜻 그대로 컬럼에 서고(칸이 없던 결과는 Profile 없음·재료 필요 없음 그대로),
 * 새 코드가 먼저 쓴 컬럼 값은 덮이지 않으며, 끝 표시가 선 뒤에는 다시 읽지 않는다.
 *
 * Rule: DL-A2
 */
class EvalRunResultOwnedColumnsMigrationTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 990_061L;

    @Autowired private EvalRunResultOwnedColumnsMigration migration;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private EvalRunRepository evalRunRepository;
    @Autowired private EvalRunResultRepository evalRunResultRepository;
    @Autowired private EntityManager entityManager;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(EvalRunResultOwnedColumnsMigration.MARKER_ID);
    }

    @Test
    void storedValuesLandInTheirColumnsWithTheSameMeaning() {
        Long run = newRun();
        Long profiled = newResult(run);
        Long plain = newResult(run);
        old(profiled, EvalRunResultOwnedColumnsMigration.FORMER_PROFILE_FIELD, "teacher_a");
        old(profiled, EvalRunResultOwnedColumnsMigration.MASKING_MATERIAL_REQUIRED_FIELD, "1");

        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        EvalRunResult moved = row(profiled);
        assertThat(moved.getEvalProfile()).isEqualTo("teacher_a");
        assertThat(moved.requiresMaskingMaterial()).isTrue();
        EvalRunResult untouched = row(plain);
        assertThat(untouched.getEvalProfile()).isNull();
        assertThat(untouched.getMaskingMaterialRequired()).isNull();
        assertThat(startupCorrections.existsById(EvalRunResultOwnedColumnsMigration.MARKER_ID)).isTrue();
    }

    @Test
    void aColumnTheNewCodeAlreadyWroteIsKeptAndAFinishedRunReadsNothing() {
        Long run = newRun();
        Long id = newResult(run);
        EvalRunResult written = row(id);
        written.setEvalProfile("teacher_b");
        evalRunResultRepository.saveAndFlush(written);
        old(id, EvalRunResultOwnedColumnsMigration.FORMER_PROFILE_FIELD, "teacher_a");

        migration.run(null);
        old(id, EvalRunResultOwnedColumnsMigration.MASKING_MATERIAL_REQUIRED_FIELD, "1");
        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        EvalRunResult after = row(id);
        assertThat(after.getEvalProfile()).isEqualTo("teacher_b");
        assertThat(after.getMaskingMaterialRequired()).isNull();
    }

    @Test
    void aNameNoProfileCouldHaveIsNotMoved() {
        Long id = newResult(newRun());
        old(id, EvalRunResultOwnedColumnsMigration.FORMER_PROFILE_FIELD,
                "not a profile name with spaces and far more than thirty characters");

        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        assertThat(row(id).getEvalProfile()).isNull();
        assertThat(startupCorrections.existsById(EvalRunResultOwnedColumnsMigration.MARKER_ID)).isTrue();
    }

    private EvalRunResult row(Long id) {
        return evalRunResultRepository.findById(id).orElseThrow();
    }

    private Long newRun() {
        return evalRunRepository.saveAndFlush(EvalRun.builder().universeId(UNIVERSE)
                .startedAt(LocalDateTime.now()).status(EvalRunStatus.COMPLETED)
                .totalCount(1).passCount(1).failCount(0).build()).getId();
    }

    private Long newResult(Long runId) {
        return evalRunResultRepository.saveAndFlush(EvalRunResult.builder().runId(runId).overallPassed(true).build())
                .getId();
    }

    private void old(Long resultId, String field, String value) {
        textStoreService.write(TextStoreEntityType.EVAL_RUN_RESULT, String.valueOf(resultId), field, value);
    }
}
