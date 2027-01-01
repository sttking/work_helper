package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.report.ReportAgentMark;
import com.daquv.quvi.service.report.ReportShareTargets;

/**
 * Purpose: invariant — 에이전트가 저장했다는 표시가 text_store 칸에서 보고서 행의 컬럼으로, 지정 공유의 받는 사람이 자기 표의 행으로
 * 옮겨질 때, 업그레이드 전에 에이전트가 저장한 보고서는 같은 Trigger 의 다음 저장이 찾고 알림에 실을 수 있으며, 받는 사람은 고른 순서 그대로 열어 본다. 새
 * 코드가 먼저 쓴 값은 덮이지 않고, 읽을 수 없는 목록과 지워진 보고서의 칸은 옮겨지지 않으며, 컬럼을 넘는 값은 바뀌거나 버려지지 않고 옛
 * 칸에 남는다. 옛 칸은 지워지고, 끝 표시가 선 뒤에는 다시 읽지 않는다.
 *
 * Rule: DL-A2
 */
class ReportAgentSaveAndShareTablesMigrationTest extends BaseIntegrationTest {

    @Autowired private ReportAgentSaveAndShareTablesMigration migration;
    @Autowired private ReportRepository reportRepository;
    @Autowired private ReportAgentMark agentMark;
    @Autowired private ReportShareTargets shareTargets;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(ReportAgentSaveAndShareTablesMigration.MARKER_ID);
    }

    @Test
    void storedMarksAndRecipientsLandOnTheirReport() {
        Long byTrigger = newReport();
        Long byTurn = newReport();
        legacy(byTrigger, ReportAgentSaveAndShareTablesMigration.LEGACY_AGENT_FIELD, "trigger-mig");
        legacy(byTurn, ReportAgentSaveAndShareTablesMigration.LEGACY_AGENT_FIELD,
                ReportAgentSaveAndShareTablesMigration.LEGACY_NO_TRIGGER);
        legacy(byTrigger, ReportAgentSaveAndShareTablesMigration.LEGACY_SHARE_FIELD, "[\"user3\",\"user2\"]");

        assertThat(migration.migrate()).isEqualTo(3);

        assertThat(agentMark.latestOf("trigger-mig")).isEqualTo(byTrigger);
        assertThat(agentMark.isMarked(byTurn)).isTrue();
        assertThat(agentMark.latestOf(ReportAgentSaveAndShareTablesMigration.LEGACY_NO_TRIGGER)).isNull();
        assertThat(shareTargets.read(byTrigger)).containsExactly("user3", "user2");
        assertThat(shareTargets.reportsSharedWith("user2")).contains(byTrigger);
        assertThat(textStoreService.exists(TextStoreEntityType.CUSTOM_REPORT, String.valueOf(byTrigger),
                ReportAgentSaveAndShareTablesMigration.LEGACY_AGENT_FIELD)).isFalse();
        assertThat(textStoreService.exists(TextStoreEntityType.CUSTOM_REPORT, String.valueOf(byTrigger),
                ReportAgentSaveAndShareTablesMigration.LEGACY_SHARE_FIELD)).isFalse();
        assertThat(startupCorrections.existsById(ReportAgentSaveAndShareTablesMigration.MARKER_ID)).isTrue();
    }

    @Test
    void valuesTheNewCodeWroteAreKeptUnreadableOrOrphanSlotsAreDroppedAndAFinishedRunReadsNothing() {
        Long written = newReport();
        Long unreadable = newReport();
        agentMark.mark(written, "trigger-new");
        shareTargets.write(written, List.of("user4"));
        legacy(written, ReportAgentSaveAndShareTablesMigration.LEGACY_AGENT_FIELD, "trigger-old");
        legacy(written, ReportAgentSaveAndShareTablesMigration.LEGACY_SHARE_FIELD, "[\"user5\"]");
        legacy(unreadable, ReportAgentSaveAndShareTablesMigration.LEGACY_SHARE_FIELD, "not-json");
        legacy(written + 1_000_000L, ReportAgentSaveAndShareTablesMigration.LEGACY_AGENT_FIELD, "trigger-gone");

        migration.run(null);
        Long late = newReport();
        legacy(late, ReportAgentSaveAndShareTablesMigration.LEGACY_SHARE_FIELD, "[\"user6\"]");
        migration.run(null);

        assertThat(shareTargets.read(late)).isEmpty();

        assertThat(agentMark.latestOf("trigger-new")).isEqualTo(written);
        assertThat(agentMark.latestOf("trigger-old")).isNull();
        assertThat(agentMark.latestOf("trigger-gone")).isNull();
        assertThat(shareTargets.read(written)).containsExactly("user4");
        assertThat(shareTargets.read(unreadable)).isEmpty();
        assertThat(textStoreService.exists(TextStoreEntityType.CUSTOM_REPORT, String.valueOf(unreadable),
                ReportAgentSaveAndShareTablesMigration.LEGACY_SHARE_FIELD)).isFalse();
    }

    @Test
    void aTriggerIdLongerThanItsColumnStaysInItsOldSlot() {
        Long reportId = newReport();
        String tooLong = "t".repeat(37);
        legacy(reportId, ReportAgentSaveAndShareTablesMigration.LEGACY_AGENT_FIELD, tooLong);

        migration.migrate();

        assertThat(agentMark.isMarked(reportId)).isFalse();
        assertThat(textStoreService.read(TextStoreEntityType.CUSTOM_REPORT, String.valueOf(reportId),
                ReportAgentSaveAndShareTablesMigration.LEGACY_AGENT_FIELD)).isEqualTo(tooLong);
    }

    private Long newReport() {
        return reportRepository.saveAndFlush(
                Report.builder().userId("user1").universeId(1L).title("r").build()).getReportId();
    }

    private void legacy(Long reportId, String field, String value) {
        textStoreService.write(TextStoreEntityType.CUSTOM_REPORT, String.valueOf(reportId), field, value);
    }
}
