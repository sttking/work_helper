package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.report.ReportDataStorageService;

/**
 * Purpose: invariant — 보고서 스냅샷이 바뀐 시각이 text_store 칸에서 보고서 행의 컬럼으로 옮겨질 때, 업그레이드 전에 적힌 시각은 같은
 * 시각으로 서고, 새 코드가 먼저 적은 시각은 덮이지 않으며, 옛 칸은 지워지고 끝 표시가 선 뒤에는 다시 읽지 않는다.
 *
 * Rule: DL-A2
 */
class ReportSnapshotWrittenColumnMigrationTest extends BaseIntegrationTest {

    private static final Instant AT = Instant.parse("2026-03-04T05:06:07.890Z");

    @Autowired private ReportSnapshotWrittenColumnMigration migration;
    @Autowired private ReportRepository reportRepository;
    @Autowired private ReportDataStorageService storage;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(ReportSnapshotWrittenColumnMigration.MARKER_ID);
    }

    @Test
    void aStoredTimeLandsOnItsReportAndTheOldSlotGoes() {
        Long id = newReport();
        legacy(id, String.valueOf(AT.toEpochMilli()));

        assertThat(migration.migrate()).isEqualTo(1);

        assertThat(storage.snapshotWrittenAt(id)).isEqualTo(AT);
        assertThat(textStoreService.exists(TextStoreEntityType.CUSTOM_REPORT_DATA, String.valueOf(id),
                ReportSnapshotWrittenColumnMigration.LEGACY_FIELD)).isFalse();
        assertThat(startupCorrections.existsById(ReportSnapshotWrittenColumnMigration.MARKER_ID)).isTrue();
    }

    @Test
    void aTimeTheNewCodeAlreadyWroteIsKeptAnUnreadableOneIsDroppedAndAFinishedRunReadsNothing() {
        Long written = newReport();
        Long unreadable = newReport();
        LocalDateTime newer = LocalDateTime.of(2026, 12, 1, 0, 0);
        reportRepository.setSnapshotWrittenAt(written, newer);
        legacy(written, String.valueOf(AT.toEpochMilli()));
        legacy(unreadable, "not-a-time");

        migration.run(null);
        Long late = newReport();
        legacy(late, String.valueOf(AT.toEpochMilli()));
        migration.run(null);

        assertThat(storage.snapshotWrittenAt(late)).isNull();

        assertThat(storage.snapshotWrittenAt(written)).isEqualTo(newer.toInstant(ZoneOffset.UTC));
        assertThat(storage.snapshotWrittenAt(unreadable)).isNull();
        assertThat(textStoreService.exists(TextStoreEntityType.CUSTOM_REPORT_DATA, String.valueOf(unreadable),
                ReportSnapshotWrittenColumnMigration.LEGACY_FIELD)).isFalse();
    }

    private Long newReport() {
        return reportRepository.saveAndFlush(
                Report.builder().userId("user1").universeId(1L).title("r").build()).getReportId();
    }

    private void legacy(Long reportId, String value) {
        textStoreService.write(TextStoreEntityType.CUSTOM_REPORT_DATA, String.valueOf(reportId),
                ReportSnapshotWrittenColumnMigration.LEGACY_FIELD, value);
    }
}
