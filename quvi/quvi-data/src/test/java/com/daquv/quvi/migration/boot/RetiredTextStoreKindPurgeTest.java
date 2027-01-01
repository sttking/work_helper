package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.StartupCorrection;
import com.daquv.quvi.entity.TextStore;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.repository.TextStoreRepository;
import com.daquv.quvi.service.TextStoreService;

/**
 * Purpose: invariant — 더 읽지도 쓰지도 않는 text_store 종류의 행은 주인이 없으니 배포에 남지 않는다. 계정 삭제·Universe 해체가
 * 찾지 못하는 키라도, 조각이 여럿인 본문이라도 한 번의 기동 보정이 모두 지우고, 살아 있는 종류의 행은 건드리지 않는다.
 *
 * Rule: DL-C2
 */
class RetiredTextStoreKindPurgeTest extends BaseIntegrationTest {

    @Autowired private RetiredTextStoreKindPurge purge;
    @Autowired private TextStoreRepository textStoreRepository;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;

    @BeforeEach
    void forgetEarlierRuns() {
        for (RetiredTextStoreKindPurge.Batch batch : RetiredTextStoreKindPurge.BATCHES) {
            startupCorrections.deleteById(batch.markerId());
        }
    }

    @Test
    void piecesOfRetiredKindsAreRemovedAndLivingKindsStay() {
        piece("QUVIBOT_HISTORY", "user1", "history", 0);
        piece("QUVIBOT_HISTORY", "user1", "history", 1);
        piece("REPORT_MCP_DRAFT", "draft-1", "body", 0);
        piece("NOTIFICATION_LEDGER", "user1", "ledger", 0);
        piece("VARIANT_MEANING_DECISION", "7", "body", 0);
        piece("RETRIEVAL_AUTO_APPLY", "7", "afterMerge", 0);
        piece("PROMPT", "7", "body", 0);
        piece("BOT_EVENT", "11", "eventData", 0);
        textStoreService.write(TextStoreEntityType.REPORT_FOLDER, "user1", "body", "{\"folders\":[]}");

        purge.run(null);

        assertThat(textStoreRepository.findAll()).extracting(TextStore::getEntityType)
                .doesNotContainAnyElementsOf(RetiredTextStoreKindPurge.BATCHES.stream()
                        .flatMap(batch -> batch.kinds().stream()).toList());
        assertThat(textStoreService.read(TextStoreEntityType.REPORT_FOLDER, "user1", "body"))
                .isEqualTo("{\"folders\":[]}");
        for (RetiredTextStoreKindPurge.Batch batch : RetiredTextStoreKindPurge.BATCHES) {
            assertThat(startupCorrections.existsById(batch.markerId())).isTrue();
        }
    }

    @Test
    void aBatchAddedLaterRunsWhereAnEarlierBatchAlreadyFinished() {
        startupCorrections.save(StartupCorrection.builder()
                .correctionName(RetiredTextStoreKindPurge.BATCHES.get(0).markerId()).doneAt(LocalDateTime.now()).build());
        piece("VARIANT_MEANING_DECISION", "7", "body", 0);

        purge.run(null);

        assertThat(textStoreRepository.findAll()).extracting(TextStore::getEntityType)
                .doesNotContain("VARIANT_MEANING_DECISION");
    }

    private void piece(String kind, String entityId, String field, int seq) {
        textStoreRepository.saveAndFlush(TextStore.builder()
                .entityType(kind).entityId(entityId).fieldName(field).seq(seq).content("piece " + seq).build());
    }
}
