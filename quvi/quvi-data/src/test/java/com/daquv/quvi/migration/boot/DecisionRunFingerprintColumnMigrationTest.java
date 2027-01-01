package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.TrainingRunStatus;
import com.daquv.quvi.entity.DecisionTrainingRun;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.DecisionTrainingRunRepository;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.service.TextStoreService;

import jakarta.persistence.EntityManager;

/**
 * Purpose: invariant — Training Run 의 Semantic Layer 지문이 text_store 칸에서 run 행의 컬럼으로 옮겨질 때, 배포에 저장돼 있던
 * 지문은 기동 한 번으로 그 run 의 행에 같은 값으로 서고, 새 코드가 먼저 쓴 컬럼 값은 덮이지 않으며, 끝 표시가 선 뒤에는 다시 읽지
 * 않는다.
 *
 * Rule: DL-A2
 */
class DecisionRunFingerprintColumnMigrationTest extends BaseIntegrationTest {

    @Autowired private DecisionRunFingerprintColumnMigration migration;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private DecisionTrainingRunRepository runRepository;
    @Autowired private EntityManager entityManager;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(DecisionRunFingerprintColumnMigration.MARKER_ID);
    }

    @Test
    void aStoredFingerprintLandsOnItsOwnRunsRow() {
        Long stored = run(null);
        Long none = run(null);
        old(stored, "a".repeat(64));

        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        assertThat(row(stored).getSemanticFingerprint()).isEqualTo("a".repeat(64));
        assertThat(row(none).getSemanticFingerprint()).isNull();
        assertThat(startupCorrections.existsById(DecisionRunFingerprintColumnMigration.MARKER_ID)).isTrue();
    }

    @Test
    void aValueTheNewCodeAlreadyWroteIsKeptAndAFinishedRunReadsNothing() {
        Long written = run("new");
        Long late = run(null);
        old(written, "old");

        migration.run(null);
        old(late, "late");
        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        assertThat(row(written).getSemanticFingerprint()).isEqualTo("new");
        assertThat(row(late).getSemanticFingerprint()).isNull();
    }

    private DecisionTrainingRun row(Long id) {
        return runRepository.findById(id).orElseThrow();
    }

    private Long run(String fingerprint) {
        return runRepository.saveAndFlush(DecisionTrainingRun.builder()
                .universeId(1L)
                .nodeType(NodeType.LABEL_REVIEW)
                .versionId(1L)
                .status(TrainingRunStatus.DONE)
                .semanticFingerprint(fingerprint)
                .build()).getId();
    }

    private void old(Long runId, String fingerprint) {
        textStoreService.write(TextStoreEntityType.DECISION_RUN, String.valueOf(runId),
                DecisionRunFingerprintColumnMigration.FINGERPRINT_FIELD, fingerprint);
    }
}
