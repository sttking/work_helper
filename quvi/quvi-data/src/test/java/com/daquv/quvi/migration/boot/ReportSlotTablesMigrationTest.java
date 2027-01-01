package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.report.ReportDataSlots.ValueSlot;
import com.daquv.quvi.service.report.ReportDataStorageService;

/**
 * Purpose: invariant — 보고서 dataset 칸의 등록(초안의 소유자·쓰기 시각, 사람 칸과 값 칸의 지문·쓰기 시각)이 text_store 칸에서 칸마다의
 * 행으로 옮겨질 때, 업그레이드 전의 초안은 같은 소유자를 지키고 같은 시각에 거둬지며, 쓰기 시각이 없던 초안은 지금부터 유예 시간을 센다.
 * 업그레이드 전에 채운 사람 칸·값 칸은 다시 돌지 않고 읽히며 계정 삭제가 찾는다. 옛 칸은 지워지고 칸의 행은 남는다.
 *
 * Rule: DL-A2
 */
class ReportSlotTablesMigrationTest extends BaseIntegrationTest {

    private static final Instant AT = Instant.parse("2026-03-04T05:06:07.890Z");

    @Autowired private ReportSlotTablesMigration migration;
    @Autowired private ReportDataStorageService storage;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(ReportSlotTablesMigration.MARKER_ID);
    }

    @Test
    void aDraftKeepsItsOwnerAndTimeAndOneWithoutATimeStartsItsGraceNow() {
        legacyDraft("draft-mig-a", "user1", String.valueOf(AT.toEpochMilli()));
        legacyDraft("draft-mig-b", null, null);
        Instant before = Instant.now().minusSeconds(1);

        migration.migrate();

        assertThat(storage.readDraftOwner("draft-mig-a")).isEqualTo("user1");
        assertThat(storage.draftWrittenAt("draft-mig-a")).isEqualTo(AT);
        assertThat(storage.readDraftView("draft-mig-a")).isEqualTo("{}");
        assertThat(storage.draftsToSweep(AT.plusSeconds(1), 100)).contains("draft-mig-a").doesNotContain("draft-mig-b");
        assertThat(storage.readDraftOwner("draft-mig-b")).isNull();
        assertThat(storage.draftWrittenAt("draft-mig-b")).isAfter(before);
        assertThat(textStoreService.exists(TextStoreEntityType.CUSTOM_REPORT_DATA_DRAFT, "draft-mig-a",
                ReportSlotTablesMigration.LEGACY_OWNER)).isFalse();
        assertThat(textStoreService.exists(TextStoreEntityType.CUSTOM_REPORT_DATA_DRAFT, "draft-mig-a",
                ReportSlotTablesMigration.LEGACY_WRITTEN)).isFalse();
        assertThat(startupCorrections.existsById(ReportSlotTablesMigration.MARKER_ID)).isTrue();
    }

    @Test
    void filledViewerAndValueSlotsStayFreshAndLeaveWithTheirAccount() {
        String viewer = "93:user2";
        String value = "93:user2:1";
        legacySlot(TextStoreEntityType.CUSTOM_REPORT_DATA_VIEWER, viewer, "stamp-v", String.valueOf(AT.toEpochMilli()));
        legacySlot(TextStoreEntityType.CUSTOM_REPORT_DATA_VALUES, value, "stamp-p", String.valueOf(AT.toEpochMilli()));
        legacySlot(TextStoreEntityType.CUSTOM_REPORT_DATA_VALUES, "not-a-slot", "stamp-x", null);

        migration.migrate();

        ValueSlot slot = new ValueSlot("93", "user2", 1);
        assertThat(storage.hasFreshViewerSnapshot(93L, "user2", "stamp-v")).isTrue();
        assertThat(storage.viewerSnapshotWrittenAt(93L, "user2")).isEqualTo(AT);
        assertThat(storage.hasFreshValueRun(slot, "stamp-p")).isTrue();
        assertThat(textStoreService.exists(TextStoreEntityType.CUSTOM_REPORT_DATA_VIEWER, viewer,
                ReportSlotTablesMigration.LEGACY_SRC)).isFalse();
        assertThat(textStoreService.exists(TextStoreEntityType.CUSTOM_REPORT_DATA_VALUES, value,
                ReportSlotTablesMigration.LEGACY_WRITTEN)).isFalse();
        assertThat(textStoreService.exists(TextStoreEntityType.CUSTOM_REPORT_DATA_VIEWER, viewer, "ds:0:meta")).isTrue();

        storage.purgeForUserDeletion("user2");

        assertThat(storage.hasFreshViewerSnapshot(93L, "user2", "stamp-v")).isFalse();
        assertThat(storage.hasFreshValueRun(slot, "stamp-p")).isFalse();
        assertThat(textStoreService.exists(TextStoreEntityType.CUSTOM_REPORT_DATA_VIEWER, viewer, "ds:0:meta")).isFalse();
        assertThat(textStoreService.exists(TextStoreEntityType.CUSTOM_REPORT_DATA_VALUES, value, "ds:1:meta")).isFalse();
    }

    @Test
    void aSlotTheNewCodeAlreadyRegisteredIsNotOverwrittenAndAFinishedRunReadsNothing() {
        storage.saveDraftView("draft-mig-c", "user1", "{}");
        legacyDraft("draft-mig-c", "user9", String.valueOf(AT.toEpochMilli()));

        migration.run(null);
        legacyDraft("draft-mig-late", "user9", String.valueOf(AT.toEpochMilli()));
        migration.run(null);

        assertThat(storage.readDraftOwner("draft-mig-c")).isEqualTo("user1");
        assertThat(storage.draftWrittenAt("draft-mig-c")).isNotEqualTo(AT);
        assertThat(storage.readDraftOwner("draft-mig-late")).isNull();
    }

    private void legacyDraft(String draftId, String owner, String written) {
        textStoreService.write(TextStoreEntityType.CUSTOM_REPORT_DATA_DRAFT, draftId, "_view", "{}");
        if (owner != null) {
            textStoreService.write(TextStoreEntityType.CUSTOM_REPORT_DATA_DRAFT, draftId,
                    ReportSlotTablesMigration.LEGACY_OWNER, owner);
        }
        if (written != null) {
            textStoreService.write(TextStoreEntityType.CUSTOM_REPORT_DATA_DRAFT, draftId,
                    ReportSlotTablesMigration.LEGACY_WRITTEN, written);
        }
    }

    private void legacySlot(TextStoreEntityType type, String entityId, String src, String written) {
        int idx = entityId.chars().filter(c -> c == ':').count() == 2
                ? Integer.parseInt(entityId.substring(entityId.lastIndexOf(':') + 1)) : 0;
        textStoreService.write(type, entityId, "ds:" + idx + ":meta",
                "{\"idx\":" + idx + ",\"label\":\"l\",\"rowCount\":1}");
        textStoreService.write(type, entityId, "ds:" + idx + ":cols", "[]");
        textStoreService.write(type, entityId, ReportSlotTablesMigration.LEGACY_SRC, src);
        if (written != null) {
            textStoreService.write(type, entityId, ReportSlotTablesMigration.LEGACY_WRITTEN, written);
        }
    }
}
