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
 * Purpose: invariant — Eval Run 이 시작한 Branch·분기점이 text_store 칸에서 run 행의 컬럼으로 옮겨질 때, 배포에 저장돼 있던 값이
 * 기동 한 번으로 같은 값으로 읽히고, 옛 칸은 남지 않으며, 새 코드가 먼저 쓴 컬럼 값은 덮이지 않고, 끝 표시가 선 뒤에는 다시 읽지
 * 않는다.
 *
 * Rule: DL-A2
 */
class EvalRunStartedOnColumnsMigrationTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 990_091L;
    private static final String ORIGIN = EvalRunStartedOnColumnsMigration.SETTINGS_ORIGIN_FIELD;

    @Autowired private EvalRunStartedOnColumnsMigration migration;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private EvalRunRepository evalRunRepository;
    @Autowired private EntityManager entityManager;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(EvalRunStartedOnColumnsMigration.MARKER_ID);
    }

    @Test
    void storedStartsLandInTheRowAndTheOldFieldIsGone() {
        Long branchRun = newRun();
        Long mainRun = newRun();
        Long broken = newRun();
        old(branchRun, ORIGIN, "{\"kind\":\"BRANCH\",\"branchName\":\"work\",\"branchVersion\":3,\"branchVersionId\":41,"
                + "\"baseVersionId\":40,\"baseVersionNumber\":7,\"baseBranchName\":\"main\"}");
        old(mainRun, ORIGIN, "{\"kind\":\"MAIN_COMMIT\",\"baseVersionId\":40,\"baseVersionNumber\":7,"
                + "\"baseBranchName\":\"main\"}");
        old(broken, ORIGIN, "{broken");

        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        EvalRun branch = row(branchRun);
        assertThat(branch.getStartedOnKind()).isEqualTo("BRANCH");
        assertThat(branch.getStartedOnBranchName()).isEqualTo("work");
        assertThat(branch.getStartedOnBranchVersion()).isEqualTo(3);
        assertThat(branch.getStartedOnBranchVersionId()).isEqualTo(41L);
        assertThat(branch.getStartedOnBaseVersionId()).isEqualTo(40L);
        assertThat(branch.getStartedOnBaseVersionNumber()).isEqualTo(7);
        assertThat(branch.getStartedOnBaseBranchName()).isEqualTo("main");

        EvalRun main = row(mainRun);
        assertThat(main.getStartedOnKind()).isEqualTo("MAIN_COMMIT");
        assertThat(main.getStartedOnBranchName()).isNull();
        assertThat(main.getStartedOnBaseVersionId()).isEqualTo(40L);

        assertThat(row(broken).getStartedOnKind()).isNull();
        for (Long run : new Long[] {branchRun, mainRun, broken}) {
            assertThat(textStoreService.read(TextStoreEntityType.EVAL_RUN, String.valueOf(run), ORIGIN)).isNull();
        }
        assertThat(startupCorrections.existsById(EvalRunStartedOnColumnsMigration.MARKER_ID)).isTrue();
    }

    @Test
    void columnsTheNewCodeAlreadyWroteAreKeptAndAFinishedRunReadsNothing() {
        Long written = newRun();
        Long later = newRun();
        evalRunRepository.fillStartedOn(written, "MAIN_COMMIT", null, null, null, 5L, 1, "main");
        old(written, ORIGIN, "{\"kind\":\"BRANCH\",\"branchName\":\"work\"}");

        migration.run(null);
        old(later, ORIGIN, "{\"kind\":\"BRANCH\",\"branchName\":\"work\"}");
        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        assertThat(row(written).getStartedOnKind()).isEqualTo("MAIN_COMMIT");
        assertThat(row(later).getStartedOnKind()).isNull();
    }

    private EvalRun row(Long id) {
        return evalRunRepository.findById(id).orElseThrow();
    }

    private Long newRun() {
        return evalRunRepository.saveAndFlush(EvalRun.builder().universeId(UNIVERSE)
                .startedAt(LocalDateTime.now()).status(EvalRunStatus.COMPLETED)
                .totalCount(1).passCount(1).failCount(0).build()).getId();
    }

    private void old(Long runId, String field, String value) {
        textStoreService.write(TextStoreEntityType.EVAL_RUN, String.valueOf(runId), field, value);
    }
}
