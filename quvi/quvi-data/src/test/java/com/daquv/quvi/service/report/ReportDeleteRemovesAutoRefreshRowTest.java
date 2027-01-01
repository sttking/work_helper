package com.daquv.quvi.service.report;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.report.ReportRefreshPolicy;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.repository.ReportAutoRefreshRepository;
import com.daquv.quvi.repository.ReportRepository;

/**
 * Purpose: invariant — 자동 갱신의 정책과 실행 상태는 보고서 행과 함께 사라진다. 참조 무결성은 app 이 지키므로 보고서를 지우는 쪽이
 * 정책 행도 지우지 않으면 tick 이 지워진 보고서의 행을 계속 훑는다.
 *
 * Rule: DL-I20
 */
class ReportDeleteRemovesAutoRefreshRowTest extends BaseIntegrationTest {

    @Autowired private ReportCrudService crudService;
    @Autowired private ReportRepository reportRepository;
    @Autowired private RefreshPolicyStore policyStore;
    @Autowired private ReportAutoRefreshRepository autoRefreshRepository;

    @Test
    void deletingAReportDeletesItsAutoRefreshRow() {
        Report report = reportRepository.save(
                Report.builder().userId("user1").universeId(1L).title("r").build());
        Long id = report.getReportId();
        ReportRefreshPolicy policy = new ReportRefreshPolicy();
        policy.setEnabled(true);
        policyStore.writeReportPolicy(id, policy);
        assertThat(policyStore.enabledReportIdsAfter(id - 1, 10)).contains(id);

        crudService.delete(id, ReportActor.ownerOf(report));

        assertThat(autoRefreshRepository.findByReportId(id)).isEmpty();
        assertThat(policyStore.enabledReportIdsAfter(id - 1, 10)).doesNotContain(id);
    }
}
