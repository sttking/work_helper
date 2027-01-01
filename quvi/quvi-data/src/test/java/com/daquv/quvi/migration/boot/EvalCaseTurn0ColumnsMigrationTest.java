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
 * Purpose: invariant — Eval Case 의 turn 0 기대 종류와 Gold 실행 좌표가 text_store 칸에서 그 행의 컬럼으로 옮겨질 때, 배포에 저장돼
 * 있던 값이 기동 한 번으로 같은 뜻 그대로 컬럼에 서고(칸이 없던 케이스와 미선언으로 읽히던 종류는 비어 있음 그대로), 옛 칸은 남지
 * 않으며, 새 코드가 먼저 쓴 컬럼 값은 덮이지 않고, 끝 표시가 선 뒤에는 다시 읽지 않는다.
 *
 * Rule: DL-A2
 */
class EvalCaseTurn0ColumnsMigrationTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 990_052L;

    @Autowired private EvalCaseTurn0ColumnsMigration migration;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private EvalCaseRepository evalCaseRepository;
    @Autowired private EntityManager entityManager;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(EvalCaseTurn0ColumnsMigration.MARKER_ID);
    }

    @Test
    void storedValuesLandInTheirColumnsWithTheSameMeaningAndTheOldFieldsAreGone() {
        Integer declared = newCase(1);
        Integer plain = newCase(2);
        Integer retired = newCase(3);
        old(declared, EvalCaseTurn0ColumnsMigration.OUTCOME_TYPE_FIELD, "ASKS_CLARIFICATION");
        old(declared, EvalCaseTurn0ColumnsMigration.GOLD_SOURCE_FIELD, "42");
        old(retired, EvalCaseTurn0ColumnsMigration.OUTCOME_TYPE_FIELD, "NO_DATA");

        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        EvalCase moved = row(declared);
        assertThat(moved.getTurn0OutcomeType()).isEqualTo("ASKS_CLARIFICATION");
        assertThat(moved.getTurn0GoldSourceId()).isEqualTo(42L);
        EvalCase untouched = row(plain);
        assertThat(untouched.getTurn0OutcomeType()).isNull();
        assertThat(untouched.getTurn0GoldSourceId()).isNull();
        assertThat(row(retired).getTurn0OutcomeType()).isNull();
        for (Integer id : new Integer[] {declared, retired}) {
            assertThat(textStoreService.read(TextStoreEntityType.EVAL_CASE, String.valueOf(id),
                    EvalCaseTurn0ColumnsMigration.OUTCOME_TYPE_FIELD)).isNull();
        }
        assertThat(textStoreService.read(TextStoreEntityType.EVAL_CASE, String.valueOf(declared),
                EvalCaseTurn0ColumnsMigration.GOLD_SOURCE_FIELD)).isNull();
        assertThat(startupCorrections.existsById(EvalCaseTurn0ColumnsMigration.MARKER_ID)).isTrue();
    }

    @Test
    void aColumnTheNewCodeAlreadyWroteIsKeptAndAFinishedRunReadsNothing() {
        Integer id = newCase(1);
        EvalCase written = row(id);
        written.setTurn0GoldSourceId(7L);
        evalCaseRepository.saveAndFlush(written);
        old(id, EvalCaseTurn0ColumnsMigration.GOLD_SOURCE_FIELD, "42");

        migration.run(null);
        old(id, EvalCaseTurn0ColumnsMigration.OUTCOME_TYPE_FIELD, "ASKS_CLARIFICATION");
        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        EvalCase after = row(id);
        assertThat(after.getTurn0GoldSourceId()).isEqualTo(7L);
        assertThat(after.getTurn0OutcomeType()).isNull();
    }

    private EvalCase row(Integer id) {
        return evalCaseRepository.findById(id).orElseThrow();
    }

    private Integer newCase(int displayNo) {
        return evalCaseRepository.saveAndFlush(EvalCase.builder().universeId(UNIVERSE).versionId(1L)
                .displayNo(displayNo).build()).getId();
    }

    private void old(Integer evalCaseId, String field, String value) {
        textStoreService.write(TextStoreEntityType.EVAL_CASE, String.valueOf(evalCaseId), field, value);
    }
}
