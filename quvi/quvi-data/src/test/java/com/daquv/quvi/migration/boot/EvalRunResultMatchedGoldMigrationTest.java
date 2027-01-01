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
import com.daquv.quvi.service.eval.EvalRunService;

import jakarta.persistence.EntityManager;

/**
 * Purpose: invariant — 대체 Gold 로 통과한 결과의 {번호, 이유} 칸이 번호는 결과 행의 컬럼으로, 이유는 text_store 의 제 칸으로 나뉠
 * 때, 배포에 저장돼 있던 값이 기동 한 번으로 같은 번호·이유로 읽히고(칸이 없던 결과는 주 Gold 판정 그대로), 옛 칸은 남지 않으며,
 * 새 코드가 먼저 쓴 번호는 덮이지 않고, 끝 표시가 선 뒤에는 다시 읽지 않는다.
 *
 * Rule: DL-A2
 */
class EvalRunResultMatchedGoldMigrationTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 990_092L;
    private static final String OLD = EvalRunResultMatchedGoldMigration.MATCHED_GOLD_FIELD;
    private static final String REASON = EvalRunService.FIELD_MATCHED_GOLD_REASON;

    @Autowired private EvalRunResultMatchedGoldMigration migration;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private EvalRunRepository evalRunRepository;
    @Autowired private EvalRunResultRepository evalRunResultRepository;
    @Autowired private EntityManager entityManager;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(EvalRunResultMatchedGoldMigration.MARKER_ID);
    }

    @Test
    void storedVariantAndReasonAreSplitAndTheOldFieldIsGone() {
        Long run = newRun();
        Long withReason = newResult(run);
        Long withoutReason = newResult(run);
        Long primary = newResult(run);
        Long broken = newResult(run);
        old(withReason, "{\"variant\":2,\"reason\":\"계절조정 계열\"}");
        old(withoutReason, "{\"variant\":1,\"reason\":null}");
        old(broken, "{broken");

        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        assertThat(row(withReason).getMatchedGoldVariant()).isEqualTo(2);
        assertThat(read(withReason, REASON)).isEqualTo("계절조정 계열");
        assertThat(row(withoutReason).getMatchedGoldVariant()).isEqualTo(1);
        assertThat(read(withoutReason, REASON)).isNull();
        assertThat(row(primary).getMatchedGoldVariant()).isNull();
        assertThat(row(broken).getMatchedGoldVariant()).isNull();
        for (Long id : new Long[] {withReason, withoutReason, broken}) {
            assertThat(read(id, OLD)).isNull();
        }
        assertThat(startupCorrections.existsById(EvalRunResultMatchedGoldMigration.MARKER_ID)).isTrue();
    }

    @Test
    void aVariantTheNewCodeAlreadyWroteIsKeptAndAFinishedRunReadsNothing() {
        Long run = newRun();
        Long written = newResult(run);
        Long later = newResult(run);
        evalRunResultRepository.fillMatchedGoldVariant(written, 3);
        textStoreService.write(TextStoreEntityType.EVAL_RUN_RESULT, String.valueOf(written), REASON, "새 이유");
        old(written, "{\"variant\":1,\"reason\":\"옛 이유\"}");

        migration.run(null);
        old(later, "{\"variant\":1,\"reason\":\"옛 이유\"}");
        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        assertThat(row(written).getMatchedGoldVariant()).isEqualTo(3);
        assertThat(read(written, REASON)).isEqualTo("새 이유");
        assertThat(row(later).getMatchedGoldVariant()).isNull();
    }

    private String read(Long resultId, String field) {
        return textStoreService.read(TextStoreEntityType.EVAL_RUN_RESULT, String.valueOf(resultId), field);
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

    private void old(Long resultId, String value) {
        textStoreService.write(TextStoreEntityType.EVAL_RUN_RESULT, String.valueOf(resultId), OLD, value);
    }
}
