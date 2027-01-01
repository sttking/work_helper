package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.Nl2sqlResult;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.Nl2sqlResultRepository;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.service.TextStoreService;

import jakarta.persistence.EntityManager;

/**
 * Purpose: invariant — NL2SQL 결과의 봉인 표시가 text_store 칸에서 결과 행의 컬럼으로 옮겨질 때, 배포에 남아 있던 표시는 기동 한
 * 번으로 그 결과 행에 서고 옛 칸은 사라지며, 옮기기 전까지는 옛 칸의 표시도 봉인으로 읽힌다(빈 컬럼을 "봉인 안 됨" 으로 읽으면
 * 가릴 값이 원본으로 나간다).
 *
 * Rule: DL-A2
 */
class Nl2sqlResultOwnedColumnsMigrationTest extends BaseIntegrationTest {

    private static final TextStoreEntityType TYPE = TextStoreEntityType.NL2SQL_RESULT;

    @Autowired private Nl2sqlResultOwnedColumnsMigration migration;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private Nl2sqlResultRepository nl2sqlResultRepository;
    @Autowired private EntityManager entityManager;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(Nl2sqlResultOwnedColumnsMigration.MARKER_ID);
        // 같은 context 의 앞선 읽기가 끝 표시를 보고 기억해 두었을 수 있다.
        ReflectionTestUtils.setField(migration, "markerSeen", false);
    }

    @Test
    void storedMarksLandOnTheirOwnResultRowAndTheOldFieldsGo() {
        String all = newResult("wf-seal-mig-1");
        String users = newResult("wf-seal-mig-2");
        String plain = newResult("wf-seal-mig-3");
        old(all, Nl2sqlResultOwnedColumnsMigration.SEALED_FIELD);
        old(all, Nl2sqlResultOwnedColumnsMigration.SEALED_OPERATORS_FIELD);
        old(users, Nl2sqlResultOwnedColumnsMigration.SEALED_USERS_FIELD);

        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        assertThat(nl2sqlResultRepository.existsByWorkflowIdAndSealedTrue(all)).isTrue();
        assertThat(nl2sqlResultRepository.existsByWorkflowIdAndSealedForOperatorsTrue(all)).isTrue();
        assertThat(nl2sqlResultRepository.existsByWorkflowIdAndSealedForUsersTrue(all)).isFalse();
        assertThat(nl2sqlResultRepository.existsByWorkflowIdAndSealedForUsersTrue(users)).isTrue();
        assertThat(nl2sqlResultRepository.existsByWorkflowIdAndSealedTrue(users)).isFalse();
        assertThat(nl2sqlResultRepository.existsByWorkflowIdAndSealedTrue(plain)).isFalse();
        assertThat(textStoreService.read(TYPE, all, Nl2sqlResultOwnedColumnsMigration.SEALED_FIELD)).isNull();
        assertThat(textStoreService.read(TYPE, users, Nl2sqlResultOwnedColumnsMigration.SEALED_USERS_FIELD)).isNull();
        assertThat(startupCorrections.existsById(Nl2sqlResultOwnedColumnsMigration.MARKER_ID)).isTrue();
    }

    @Test
    void anOldMarkReadsAsSealedUntilItIsMoved() {
        String waiting = newResult("wf-seal-mig-4");
        old(waiting, Nl2sqlResultOwnedColumnsMigration.SEALED_FIELD);

        assertThat(migration.markedInOldPlace(waiting, Nl2sqlResultOwnedColumnsMigration.SEALED_FIELD)).isTrue();
        assertThat(migration.markedInOldPlace(waiting, Nl2sqlResultOwnedColumnsMigration.SEALED_USERS_FIELD)).isFalse();

        migration.run(null);

        assertThat(migration.markedInOldPlace(waiting, Nl2sqlResultOwnedColumnsMigration.SEALED_FIELD)).isFalse();
        assertThat(nl2sqlResultRepository.existsByWorkflowIdAndSealedTrue(waiting)).isTrue();
    }

    private String newResult(String workflowId) {
        nl2sqlResultRepository.saveAndFlush(Nl2sqlResult.builder().workflowId(workflowId).userId("user1").build());
        return workflowId;
    }

    private void old(String workflowId, String field) {
        textStoreService.write(TYPE, workflowId, field, Nl2sqlResultOwnedColumnsMigration.MARK);
    }
}
