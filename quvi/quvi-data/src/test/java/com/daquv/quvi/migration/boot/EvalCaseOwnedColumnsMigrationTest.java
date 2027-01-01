package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.TextStoreService;

import jakarta.persistence.EntityManager;

/**
 * Purpose: invariant — Eval Case 의 Eval Profile 이름과 Starter Question 뽑기 제외가 text_store 칸에서 그 행의 컬럼으로 옮겨질 때,
 * 배포에 저장돼 있던 값이 기동 한 번으로 같은 뜻 그대로 컬럼에 서고(칸이 없던 케이스는 가리키지 않음·뽑힘 그대로), 새 코드가 먼저
 * 쓴 컬럼 값은 덮이지 않으며, 끝 표시가 선 뒤에는 다시 읽지 않는다.
 *
 * Rule: DL-A2
 */
class EvalCaseOwnedColumnsMigrationTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 990_051L;

    @Autowired private EvalCaseOwnedColumnsMigration migration;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private EvalCaseRepository evalCaseRepository;
    @Autowired private EntityManager entityManager;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(EvalCaseOwnedColumnsMigration.MARKER_ID);
    }

    @Test
    void storedValuesLandInTheirColumnsWithTheSameMeaning() {
        Integer pointed = newCase(1);
        Integer plain = newCase(2);
        old(pointed, "testProfile", "teacher_a");
        old(pointed, "starterDraw", "false");

        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        EvalCase moved = evalCaseRepository.findById(pointed).orElseThrow();
        assertThat(moved.getEvalProfile()).isEqualTo("teacher_a");
        assertThat(moved.getStarterDraw()).isFalse();
        EvalCase untouched = evalCaseRepository.findById(plain).orElseThrow();
        assertThat(untouched.getEvalProfile()).isNull();
        assertThat(untouched.getStarterDraw()).isNull();
        assertThat(startupCorrections.existsById(EvalCaseOwnedColumnsMigration.MARKER_ID)).isTrue();
    }

    @Test
    void aColumnTheNewCodeAlreadyWroteIsKeptAndAFinishedRunReadsNothing() {
        Integer id = newCase(1);
        EvalCase row = evalCaseRepository.findById(id).orElseThrow();
        row.setEvalProfile("teacher_b");
        evalCaseRepository.saveAndFlush(row);
        old(id, "testProfile", "teacher_a");

        migration.run(null);
        old(id, "starterDraw", "false");
        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        EvalCase after = evalCaseRepository.findById(id).orElseThrow();
        assertThat(after.getEvalProfile()).isEqualTo("teacher_b");
        assertThat(after.getStarterDraw()).isNull();
    }

    @Test
    void aNameNoProfileCouldHaveIsNotMoved() {
        Integer id = newCase(1);
        old(id, "testProfile", "not a profile name with spaces and far more than thirty characters");

        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        assertThat(evalCaseRepository.findById(id).orElseThrow().getEvalProfile()).isNull();
        assertThat(startupCorrections.existsById(EvalCaseOwnedColumnsMigration.MARKER_ID)).isTrue();
    }

    private Integer newCase(int displayNo) {
        return evalCaseRepository.saveAndFlush(EvalCase.builder().universeId(UNIVERSE).versionId(1L)
                .displayNo(displayNo).build()).getId();
    }

    private void old(Integer evalCaseId, String field, String value) {
        textStoreService.write(TextStoreEntityType.EVAL_CASE, String.valueOf(evalCaseId), field, value);
    }
}
