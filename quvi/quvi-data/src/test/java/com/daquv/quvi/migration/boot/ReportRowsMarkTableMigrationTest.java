package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.ReportRowsMarkState;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.ReportRowsMarkRepository;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.report.ReportDataStorageService;

/**
 * Purpose: invariant — 거둘 보고서 dataset 행 칸의 표시가 text_store 칸에서 행 칸마다의 행으로 옮겨질 때, 업그레이드 전에 버린
 * 칸은 그대로 거둘 대상이고, 실행 중이던 칸은 연 시각을 이어받아 유예 시간이 다시 시작되지 않는다. 새 코드가 이미 쓴 표시는
 * 덮이지 않고, 옛 코드도 거두지 않던 값은 옮겨지지 않으며, 옛 칸은 지워지고 끝 표시가 선다. 행 칸의 행은 그대로다.
 *
 * Rule: DL-A2
 */
class ReportRowsMarkTableMigrationTest extends BaseIntegrationTest {

    private static final LocalDateTime OPENED = LocalDateTime.of(2026, 11, 20, 9, 15, 30);

    @Autowired private ReportRowsMarkTableMigration migration;
    @Autowired private ReportDataStorageService storage;
    @Autowired private ReportRowsMarkRepository markRepository;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(ReportRowsMarkTableMigration.MARKER_ID);
    }

    @Test
    void aDroppedRowsRefStaysDueAndItsRowsStay() {
        String ref = "R77:20261120091530:aaaaaaaaaaaa";
        textStoreService.write(TextStoreEntityType.CUSTOM_REPORT_DATA_ROWS, ref, "row:0", "[1]");
        legacy(ref, ReportRowsMarkTableMigration.LEGACY_DROP);

        assertThat(migration.migrate()).isEqualTo(1);

        assertThat(markRepository.findState(ref)).contains(ReportRowsMarkState.DROP);
        assertThat(storage.rowsToSweep(Instant.EPOCH, 100)).contains(ref);
        assertLegacyGone(ref);
        assertThat(textStoreService.read(TextStoreEntityType.CUSTOM_REPORT_DATA_ROWS, ref, "row:0")).isEqualTo("[1]");
        assertThat(startupCorrections.existsById(ReportRowsMarkTableMigration.MARKER_ID)).isTrue();
    }

    @Test
    void anOpenRowsRefKeepsTheTimeItWasOpened() {
        String ref = "S:20261120091530:bbbbbbbbbbbb";
        legacy(ref, ReportRowsMarkTableMigration.LEGACY_OPEN);

        assertThat(migration.migrate()).isEqualTo(1);

        assertThat(markRepository.findState(ref)).contains(ReportRowsMarkState.OPEN);
        assertThat(storage.rowsToSweep(OPENED.minusMinutes(1).toInstant(ZoneOffset.UTC), 100)).doesNotContain(ref);
        assertThat(storage.rowsToSweep(OPENED.plusMinutes(1).toInstant(ZoneOffset.UTC), 100)).contains(ref);
        assertLegacyGone(ref);
    }

    @Test
    void aMarkNewCodeAlreadyWroteIsNotOverwritten() {
        String ref = storage.openRows();
        legacy(ref, ReportRowsMarkTableMigration.LEGACY_DROP);

        assertThat(migration.migrate()).isZero();

        assertThat(markRepository.findState(ref)).contains(ReportRowsMarkState.OPEN);
        assertLegacyGone(ref);
    }

    @Test
    void aValueOldCodeNeverSweptIsNotMoved() {
        String ref = "S:20261120091530:cccccccccccc";
        legacy(ref, "unknown");

        assertThat(migration.migrate()).isZero();

        assertThat(markRepository.findState(ref)).isEmpty();
        assertLegacyGone(ref);
    }

    private void legacy(String ref, String state) {
        textStoreService.write(TextStoreEntityType.CUSTOM_REPORT_DATA_ROWS,
                ReportRowsMarkTableMigration.LEGACY_PREFIX + ref, ReportRowsMarkTableMigration.LEGACY_FIELD, state);
    }

    private void assertLegacyGone(String ref) {
        assertThat(textStoreService.listEntityIdsByPrefix(TextStoreEntityType.CUSTOM_REPORT_DATA_ROWS,
                ReportRowsMarkTableMigration.LEGACY_PREFIX + ref)).isEmpty();
    }
}
