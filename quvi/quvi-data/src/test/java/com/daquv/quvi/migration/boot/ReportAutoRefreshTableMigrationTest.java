package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.report.ReportRefreshPolicy;
import com.daquv.quvi.dto.report.WatermarkTarget;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.ReportAutoRefreshRepository;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.report.RefreshPolicyStore;
import com.daquv.quvi.util.JsonMappers;

/**
 * Purpose: invariant — 보고서 자동 갱신의 정책과 실행 상태가 text_store 의 JSON 한 칸에서 보고서마다의 행으로 옮겨질 때, 업그레이드
 * 전에 켜 둔 보고서는 주기·감시 대상·실행 상태까지 그대로 켜진 채 tick 의 훑기에 잡힌다. 새 코드가 이미 쓴 정책은 옛 칸으로 덮이지
 * 않고, 읽을 수 없던 칸과 지워진 보고서의 칸은 옮겨지지 않으며, 옛 칸은 지워지고 끝 표시가 선다.
 *
 * Rule: DL-A2
 */
class ReportAutoRefreshTableMigrationTest extends BaseIntegrationTest {

    @Autowired private ReportAutoRefreshTableMigration migration;
    @Autowired private RefreshPolicyStore policyStore;
    @Autowired private ReportAutoRefreshRepository autoRefreshRepository;
    @Autowired private ReportRepository reportRepository;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(ReportAutoRefreshTableMigration.MARKER_ID);
    }

    @Test
    void anEnabledPolicyStaysEnabledWithItsScheduleAndRunStateAfterTheMove() {
        Long id = newReport();
        legacy(id, "{\"enabled\":true,\"intervalSec\":600,\"probes\":[{\"table\":\"sales.orders\","
                + "\"expression\":\"MAX(updated_at)\",\"sourceId\":11}],\"lastProbeValue\":\"sales.orders=7\","
                + "\"lastCheckedAt\":\"2026-11-30T09:00:00\",\"consecutiveFailures\":2,"
                + "\"lastErrorReason\":\"the query timed out\"}");

        assertThat(migration.migrate()).isEqualTo(1);

        ReportRefreshPolicy moved = policyStore.readReportPolicy(id);
        assertThat(moved.isEnabled()).isTrue();
        assertThat(moved.getIntervalSec()).isEqualTo(600);
        assertThat(moved.probeTables()).containsExactly("sales.orders");
        assertThat(moved.getLastProbeValue()).isEqualTo("sales.orders=7");
        assertThat(moved.getConsecutiveFailures()).isEqualTo(2);
        assertThat(moved.getLastErrorReason()).isEqualTo("the query timed out");
        assertThat(policyStore.enabledReportIdsAfter(id - 1, 10)).contains(id);
        assertThat(textStoreService.exists(TextStoreEntityType.CUSTOM_REPORT, String.valueOf(id),
                ReportAutoRefreshTableMigration.LEGACY_FIELD)).isFalse();
        assertThat(startupCorrections.existsById(ReportAutoRefreshTableMigration.MARKER_ID)).isTrue();
    }

    @Test
    void aPolicyNewCodeAlreadyWroteIsNotOverwritten() {
        Long id = newReport();
        ReportRefreshPolicy written = new ReportRefreshPolicy();
        written.setIntervalSec(1800);
        policyStore.writeReportPolicy(id, written);
        legacy(id, "{\"enabled\":true,\"intervalSec\":600}");

        assertThat(migration.migrate()).isZero();

        ReportRefreshPolicy kept = policyStore.readReportPolicy(id);
        assertThat(kept.isEnabled()).isFalse();
        assertThat(kept.getIntervalSec()).isEqualTo(1800);
        assertThat(textStoreService.exists(TextStoreEntityType.CUSTOM_REPORT, String.valueOf(id),
                ReportAutoRefreshTableMigration.LEGACY_FIELD)).isFalse();
    }

    @Test
    void anUnreadableSlotAndASlotOfADeletedReportAreDroppedNotMoved() {
        Long broken = newReport();
        legacy(broken, "{not json");
        Long gone = broken + 1000;
        legacy(gone, "{\"enabled\":true}");

        assertThat(migration.migrate()).isZero();

        assertThat(autoRefreshRepository.findByReportId(broken)).isEmpty();
        assertThat(autoRefreshRepository.findByReportId(gone)).isEmpty();
        assertThat(textStoreService.exists(TextStoreEntityType.CUSTOM_REPORT, String.valueOf(broken),
                ReportAutoRefreshTableMigration.LEGACY_FIELD)).isFalse();
        assertThat(textStoreService.exists(TextStoreEntityType.CUSTOM_REPORT, String.valueOf(gone),
                ReportAutoRefreshTableMigration.LEGACY_FIELD)).isFalse();
    }

    @Test
    void aWatchListThatDoesNotFitItsColumnIsDroppedAndTheRestIsMoved() {
        Long id = newReport();
        ReportRefreshPolicy policy = new ReportRefreshPolicy();
        policy.setEnabled(true);
        policy.setProbes(IntStream.range(0, 200)
                .mapToObj(i -> new WatermarkTarget("sales.orders_" + i, "MAX(updated_at)", 11L)).toList());
        legacy(id, toJson(policy));

        assertThat(migration.migrate()).isEqualTo(1);

        ReportRefreshPolicy moved = policyStore.readReportPolicy(id);
        assertThat(moved.isEnabled()).isTrue();
        assertThat(moved.probeTables()).isEqualTo(List.of());
    }

    private Long newReport() {
        return reportRepository.save(Report.builder().userId("user1").universeId(1L).title("r").build()).getReportId();
    }

    // 옛 코드가 남긴 모양 — 정책 전체를 JSON 한 칸에 썼다.
    private void legacy(Long reportId, String json) {
        textStoreService.write(TextStoreEntityType.CUSTOM_REPORT, String.valueOf(reportId),
                ReportAutoRefreshTableMigration.LEGACY_FIELD, json);
    }

    private static String toJson(ReportRefreshPolicy policy) {
        try {
            return JsonMappers.DATE_AS_STRING.writeValueAsString(policy);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
