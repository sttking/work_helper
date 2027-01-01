package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.core.annotation.AnnotationAwareOrderComparator;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.report.ReportDataStorageService;
import com.daquv.quvi.service.sql.access.AccessNotices;

/**
 * Purpose: invariant — 보고서 칸의 권한 셰이핑 고지가 text_store 칸에서 그 칸의 행으로 옮겨질 때, 업그레이드 전에 셰이핑된 행을 다시
 * 돌리지 않고 보이는 소유자 스냅샷과 사람 칸은 같은 고지를 함께 보인다 — 사람 칸의 등록 행이 같은 기동에 서더라도 그렇고, 등록 행이
 * 아직 서지 않은 기동에는 옮기지 않고 기다린다. 새 코드가 먼저 적은 고지는 덮이지 않고, 읽지 못하는 고지는 지워지며, 컬럼을 넘는 사람
 * 칸의 고지는 잘리지 않고 옛 칸에 남되 그 칸을 다시 돌게 해 고지 없이 보이지 않는다. 끝 표시가 선 뒤에는 다시 읽지 않는다.
 *
 * Rule: DL-A2
 */
class ReportAccessNoticesColumnMigrationTest extends BaseIntegrationTest {

    private static final List<String> NOTICE = AccessNotices.build(true, Set.of("aggregate"));
    private static final String NOTICE_JSON = "[\"" + NOTICE.get(0) + "\"]";
    private static final Instant AT = Instant.parse("2026-03-04T05:06:07.890Z");

    @Autowired private ReportAccessNoticesColumnMigration migration;
    @Autowired private ReportSlotTablesMigration slotMigration;
    @Autowired private ReportRepository reportRepository;
    @Autowired private ReportDataStorageService storage;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private ApplicationContext context;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(ReportAccessNoticesColumnMigration.MARKER_ID);
        startupCorrections.deleteById(ReportSlotTablesMigration.MARKER_ID);
    }

    @Test
    void anUpgradedOwnerSnapshotAndViewerSlotShowTheirNotice() {
        Long reportId = newReport();
        legacy(TextStoreEntityType.CUSTOM_REPORT_DATA, String.valueOf(reportId), NOTICE_JSON);
        String viewer = reportId + ":user2";
        textStoreService.write(TextStoreEntityType.CUSTOM_REPORT_DATA_VIEWER, viewer, ReportSlotTablesMigration.LEGACY_SRC,
                "stamp-v");
        textStoreService.write(TextStoreEntityType.CUSTOM_REPORT_DATA_VIEWER, viewer,
                ReportSlotTablesMigration.LEGACY_WRITTEN, String.valueOf(AT.toEpochMilli()));
        legacy(TextStoreEntityType.CUSTOM_REPORT_DATA_VIEWER, viewer, NOTICE_JSON);

        // 기동이 부르는 순서 그대로 — 사람 칸의 등록 행은 같은 기동에 선다.
        for (ApplicationRunner runner : bootOrder()) {
            if (runner == slotMigration) slotMigration.migrate();
            if (runner == migration) migration.migrate();
        }

        assertThat(storage.readOwnerNotices(reportId)).isEqualTo(NOTICE);
        assertThat(storage.hasFreshViewerSnapshot(reportId, "user2", "stamp-v")).isTrue();
        assertThat(storage.readViewerNotices(reportId, "user2")).isEqualTo(NOTICE);
        assertThat(textStoreService.exists(TextStoreEntityType.CUSTOM_REPORT_DATA, String.valueOf(reportId),
                ReportAccessNoticesColumnMigration.LEGACY_FIELD)).isFalse();
        assertThat(textStoreService.exists(TextStoreEntityType.CUSTOM_REPORT_DATA_VIEWER, viewer,
                ReportAccessNoticesColumnMigration.LEGACY_FIELD)).isFalse();
        assertThat(startupCorrections.existsById(ReportAccessNoticesColumnMigration.MARKER_ID)).isTrue();
    }

    @Test
    void itWaitsUntilTheViewerSlotRowsStand() {
        Long reportId = newReport();
        String viewer = reportId + ":user4";
        textStoreService.write(TextStoreEntityType.CUSTOM_REPORT_DATA_VIEWER, viewer, ReportSlotTablesMigration.LEGACY_SRC,
                "stamp-x");
        legacy(TextStoreEntityType.CUSTOM_REPORT_DATA_VIEWER, viewer, NOTICE_JSON);

        migration.run(null);

        assertThat(startupCorrections.existsById(ReportAccessNoticesColumnMigration.MARKER_ID)).isFalse();
        assertThat(textStoreService.read(TextStoreEntityType.CUSTOM_REPORT_DATA_VIEWER, viewer,
                ReportAccessNoticesColumnMigration.LEGACY_FIELD)).isEqualTo(NOTICE_JSON);

        slotMigration.run(null);
        migration.run(null);

        assertThat(storage.readViewerNotices(reportId, "user4")).isEqualTo(NOTICE);
    }

    @Test
    void aNoticeTheNewCodeWroteIsKept_anUnreadableOneGoes_andAnOversizedViewerNoticeMakesItsSlotRunAgain() {
        Long written = newReport();
        Long unreadable = newReport();
        Long viewed = newReport();
        storage.saveOwnerNotices(written, List.of("새 코드의 고지"));
        legacy(TextStoreEntityType.CUSTOM_REPORT_DATA, String.valueOf(written), NOTICE_JSON);
        legacy(TextStoreEntityType.CUSTOM_REPORT_DATA, String.valueOf(unreadable), "not-json");
        textStoreService.write(TextStoreEntityType.CUSTOM_REPORT_DATA_VIEWER, viewed + ":user3",
                ReportSlotTablesMigration.LEGACY_SRC, "stamp-w");
        slotMigration.migrate();
        String oversized = "[\"" + "가".repeat(ReportDataStorageService.ACCESS_NOTICES_MAX_BYTES / 3) + "\"]";
        legacy(TextStoreEntityType.CUSTOM_REPORT_DATA_VIEWER, viewed + ":user3", oversized);

        migration.run(null);
        Long late = newReport();
        legacy(TextStoreEntityType.CUSTOM_REPORT_DATA, String.valueOf(late), NOTICE_JSON);
        migration.run(null);

        assertThat(storage.readOwnerNotices(written)).containsExactly("새 코드의 고지");
        assertThat(storage.readOwnerNotices(unreadable)).isEmpty();
        assertThat(textStoreService.exists(TextStoreEntityType.CUSTOM_REPORT_DATA, String.valueOf(unreadable),
                ReportAccessNoticesColumnMigration.LEGACY_FIELD)).isFalse();
        assertThat(storage.hasFreshViewerSnapshot(viewed, "user3", "stamp-w")).isFalse();
        assertThat(storage.readViewerNotices(viewed, "user3")).isEmpty();
        assertThat(textStoreService.read(TextStoreEntityType.CUSTOM_REPORT_DATA_VIEWER, viewed + ":user3",
                ReportAccessNoticesColumnMigration.LEGACY_FIELD)).isEqualTo(oversized);
        assertThat(storage.readOwnerNotices(late)).isEmpty();
        assertThat(textStoreService.read(TextStoreEntityType.CUSTOM_REPORT_DATA, String.valueOf(late),
                ReportAccessNoticesColumnMigration.LEGACY_FIELD)).isEqualTo(NOTICE_JSON);
    }

    private List<ApplicationRunner> bootOrder() {
        List<ApplicationRunner> runners = new ArrayList<>(context.getBeansOfType(ApplicationRunner.class).values());
        AnnotationAwareOrderComparator.sort(runners);
        return runners;
    }

    private Long newReport() {
        return reportRepository.saveAndFlush(
                Report.builder().userId("user1").universeId(1L).title("r").build()).getReportId();
    }

    private void legacy(TextStoreEntityType type, String entityId, String value) {
        textStoreService.write(type, entityId, ReportAccessNoticesColumnMigration.LEGACY_FIELD, value);
    }
}
