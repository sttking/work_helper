package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.service.TextStoreService;

/**
 * Purpose: invariant — 기동 보정이 끝났다는 표시는 제 table 의 한 행이고, 옛 배포가 text_store 에 남긴 표시도 끝난 것으로 읽혀
 * 올린 뒤 다시 돌지 않는다. 옛 표시는 그 보정이 남긴 칸일 때만 센다 — 다른 칸의 표시로 건너뛰면 옮길 값이 남는다.
 */
class StartupCorrectionsTest extends BaseIntegrationTest {

    @Autowired private StartupCorrections corrections;
    @Autowired private StartupCorrectionRepository repository;
    @Autowired private TextStoreService textStoreService;

    @Test
    void aMarkerAnEarlierVersionLeftInTheTextStoreCountsAsDone() {
        textStoreService.write(TextStoreEntityType.MIGRATION, "correction-a", "done", "1");

        assertThat(corrections.done("correction-a")).isTrue();
        assertThat(corrections.done("correction-b")).isFalse();
    }

    @Test
    void anOldMarkerInAnotherFieldDoesNotCount() {
        textStoreService.write(TextStoreEntityType.MIGRATION, "correction-a", "done", "1");

        assertThat(corrections.done("correction-a", "storedText")).isFalse();
    }

    @Test
    void markingTwiceLeavesOneRow() {
        corrections.markDone("correction-a");
        corrections.markDone("correction-a");

        assertThat(corrections.done("correction-a")).isTrue();
        assertThat(repository.findAll()).filteredOn(c -> c.getCorrectionName().equals("correction-a")).hasSize(1);
        assertThat(textStoreService.exists(TextStoreEntityType.MIGRATION, "correction-a", "done")).isFalse();
    }
}
