package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.TextStore;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.repository.TextStoreRepository;
import com.daquv.quvi.service.TextStoreService;

/**
 * Purpose: invariant — 이름을 바꾼 text_store 종류의 저장된 칸은 기동 보정이 한 번 새 이름으로 옮기고, 그 뒤 코드는 새 이름으로만
 * 읽는다. Query Guard 주기 실행 기록의 옛 종류 이름으로 남은 실행 오류 글·지표는 조각이 여럿이어도 새 이름으로 읽히고, 같은 칸을
 * 새 이름으로 이미 썼으면 그 값이 남는다.
 *
 * Rule: DL-A2
 */
class QueryGuardRunTextStoreKindMigrationTest extends BaseIntegrationTest {

    @Autowired private QueryGuardRunTextStoreKindMigration migration;
    @Autowired private TextStoreRepository textStoreRepository;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;

    @BeforeEach
    void forgetEarlierRun() {
        startupCorrections.deleteById(QueryGuardRunTextStoreKindMigration.MARKER_ID);
    }

    @Test
    void storedPiecesUnderTheFormerKindAreReadUnderTheNewKind() {
        piece("7", "metrics_json", 0, "[{\"dbConnectionId\":");
        piece("7", "metrics_json", 1, "1}]");
        piece("7", "error_message", 0, "denied");

        migration.run(null);

        assertThat(textStoreService.read(TextStoreEntityType.QUERY_GUARD_RUN, "7", "metrics_json"))
                .isEqualTo("[{\"dbConnectionId\":1}]");
        assertThat(textStoreService.read(TextStoreEntityType.QUERY_GUARD_RUN, "7", "error_message"))
                .isEqualTo("denied");
        assertThat(textStoreRepository.findAll()).extracting(TextStore::getEntityType)
                .doesNotContain(QueryGuardRunTextStoreKindMigration.FORMER_KIND);
        assertThat(startupCorrections.existsById(QueryGuardRunTextStoreKindMigration.MARKER_ID)).isTrue();
    }

    @Test
    void aFieldAlreadyWrittenUnderTheNewKindKeepsItsValue() {
        piece("8", "error_message", 0, "old");
        piece("8", "error_message", 1, " tail");
        textStoreService.write(TextStoreEntityType.QUERY_GUARD_RUN, "8", "error_message", "new");

        migration.run(null);

        assertThat(textStoreService.read(TextStoreEntityType.QUERY_GUARD_RUN, "8", "error_message")).isEqualTo("new");
        assertThat(startupCorrections.existsById(QueryGuardRunTextStoreKindMigration.MARKER_ID)).isTrue();
    }

    private void piece(String entityId, String field, int seq, String content) {
        textStoreRepository.saveAndFlush(TextStore.builder().entityType(QueryGuardRunTextStoreKindMigration.FORMER_KIND)
                .entityId(entityId).fieldName(field).seq(seq).content(content).build());
    }
}
