package com.daquv.quvi.service.report;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.report.ReportSaveRequest;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-12-11 보고서 수정·갱신 turn 의 "다룬 보고서" 가 기록되지 않았다: 기록이 turn 행을 고치는 UPDATE 인데
 * 행이 서기 전에 불려 0행이었다. 그 turn 이 끝난 뒤 turn 행에 다룬 보고서가 남아 있는지를 실제 DB 로 본다 — 끝맺음(완료 전이)이
 * 행을 통째로 저장해도 덮이지 않는다.
 */
class ReportTurnRecordsTheReportItTouchedTest extends BaseIntegrationTest {

    private static final String OWNER = "report-turn-owner";
    private static final Long UNIVERSE = 920_711L;

    @Autowired private ReportCrudService crudService;
    @Autowired private ReportService reportService;
    @Autowired private UserRepository userRepository;
    @Autowired private WorkflowRepository workflowRepository;
    @PersistenceContext private EntityManager em;

    private Long reportId;

    @BeforeEach
    void setUp() {
        User user = userRepository.saveAndFlush(User.builder().userId(OWNER).userPwd("pw").userNm(OWNER).build());
        user.assignUniverse(UNIVERSE);
        userRepository.saveAndFlush(user);
        ReportSaveRequest request = new ReportSaveRequest();
        request.setTitle("월별 매출");
        request.setUserQuestion("월별 매출을 보여줘");
        request.setSqlQuery("SELECT 1");
        request.setTemplateSource("<div>view-spec</div>");
        reportId = crudService.save(request, OWNER).getReportId();
        em.flush();
        em.clear();
    }

    @Test
    void anUpdateTurnKeepsTheReportItTouched() {
        ReportSaveRequest edit = new ReportSaveRequest();
        edit.setTitle("월별 매출 (수정)");

        Map<String, Object> result = reportService.updateWithBookmark(reportId, edit, OWNER).join();

        assertThat(subjectOf((String) result.get("workflowId"))).isEqualTo(reportId);
    }

    @Test
    void aRefreshTurnKeepsTheReportItTouched() {
        String workflowId = reportService.refresh(reportId, OWNER).getWorkflowId();

        assertThat(subjectOf(workflowId)).isEqualTo(reportId);
    }

    private Long subjectOf(String workflowId) {
        em.flush();
        em.clear();
        Workflow turn = workflowRepository.findByWorkflowId(workflowId).orElseThrow();
        return turn.getSubjectReportId();
    }
}
