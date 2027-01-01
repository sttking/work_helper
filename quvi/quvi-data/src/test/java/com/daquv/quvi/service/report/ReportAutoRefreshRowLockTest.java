package com.daquv.quvi.service.report;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.report.ReportRefreshPolicy;
import com.daquv.quvi.repository.ReportAutoRefreshRepository;

/**
 * Purpose: boundary — 자동 갱신의 읽어 고쳐 쓰는 두 경로(저장·확인 결과)는 실제 DB 에서 행 잠금 질의로 읽는다.
 * 잠금 없이 읽으면 확인 결과가 그 사이의 저장을 옛 값으로 덮는다.
 */
class ReportAutoRefreshRowLockTest extends BaseIntegrationTest {

    private static final Long REPORT_ID = 9101L;

    @Autowired private RefreshPolicyStore policyStore;
    @Autowired private ReportAutoRefreshRepository repository;

    @Test
    void settingsSaveAndRunStateMergeOverTheLockedRow() {
        ReportRefreshPolicy seed = new ReportRefreshPolicy();
        seed.setEnabled(true);
        seed.setIntervalSec(600);
        policyStore.writeReportPolicy(REPORT_ID, seed);

        assertThat(repository.lockByReportId(REPORT_ID)).isPresent();
        assertThat(repository.lockByReportId(REPORT_ID + 1)).isEmpty();

        ReportRefreshPolicy edited = new ReportRefreshPolicy();
        edited.setEnabled(false);
        edited.setIntervalSec(900);
        policyStore.writeUserSettings(REPORT_ID, edited, false);
        LocalDateTime checkedAt = LocalDateTime.of(2026, 9, 1, 3, 0);
        policyStore.applyRunState(REPORT_ID, new RefreshPolicyStore.RunState(
                checkedAt, null, null, List.of(), null, null));

        ReportRefreshPolicy stored = policyStore.readReportPolicy(REPORT_ID);
        assertThat(stored.isEnabled()).isFalse();
        assertThat(stored.getIntervalSec()).isEqualTo(900);
        assertThat(stored.getLastCheckedAt()).isEqualTo(checkedAt);
    }
}
