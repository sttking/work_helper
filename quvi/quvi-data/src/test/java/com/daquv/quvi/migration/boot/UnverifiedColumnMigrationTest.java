package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.service.TextStoreService;

import jakarta.persistence.EntityManager;

/**
 * Purpose: invariant — semantic table 의 Unverified 표시가 text_store 칸에서 그 행의 컬럼으로 옮겨질 때, 배포에 남아 있던 표시는 기동
 * 한 번으로 그 칸의 행에만 서고(칸이 없던 행은 다른 version 의 같은 테이블이어도 확인된 그대로), 끝 표시가 선 뒤에는 다시 읽지 않는다.
 *
 * Rule: DL-A2
 */
class UnverifiedColumnMigrationTest extends BaseIntegrationTest {

    private static final Long BRANCH = 990_061L;
    private static final Long MAIN = 990_062L;

    @Autowired private UnverifiedColumnMigration migration;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private EntityManager entityManager;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(UnverifiedColumnMigration.MARKER_ID);
    }

    @Test
    void aStoredMarkLandsOnItsOwnVersionsRowOnly() {
        SemanticTable marked = newTable(BRANCH, "ORDERS");
        SemanticTable plain = newTable(BRANCH, "CUSTOMERS");
        SemanticTable mainCopy = newTable(MAIN, "ORDERS");
        old(marked);

        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        assertThat(reload(marked).isUnverified()).isTrue();
        assertThat(reload(plain).isUnverified()).isFalse();
        assertThat(reload(mainCopy).isUnverified()).isFalse();
        assertThat(startupCorrections.existsById(UnverifiedColumnMigration.MARKER_ID)).isTrue();
    }

    @Test
    void aFinishedRunReadsNothing() {
        SemanticTable table = newTable(BRANCH, "ORDERS");

        migration.run(null);
        old(table);
        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        assertThat(reload(table).isUnverified()).isFalse();
    }

    private SemanticTable newTable(Long versionId, String tableName) {
        return tableRepository.saveAndFlush(SemanticTable.builder()
                .versionId(versionId).universeSourceId(1L).tableName(tableName).build());
    }

    private SemanticTable reload(SemanticTable table) {
        return tableRepository.findById(new SemanticTable.PK(table.getTableId(), table.getVersionId())).orElseThrow();
    }

    private void old(SemanticTable table) {
        textStoreService.write(TextStoreEntityType.GRAPH_TABLE, table.getVersionId() + ":" + table.getTableId(),
                UnverifiedColumnMigration.UNVERIFIED_FIELD, "true");
    }
}
