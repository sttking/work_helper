package com.daquv.quvi.service.report;

import com.daquv.quvi.repository.WorkflowRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 보고서 턴이 다룬 보고서를 그 turn 행에 적는다 — 운영자 발화 상세가 그 턴에서 그 보고서로 건너가는 길이다.
 * 기록은 그 행의 UPDATE 라 <b>{@code quvi_workflow} 행이 선 뒤에 부른다</b> — 앞서 부르면 아무것도 남지 않는다.
 *
 * <p><b>실패는 절대 턴을 막지 않는다</b> — 이 기록은 관측이다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReportDocumentRecorder {

    private final WorkflowRepository workflowRepository;

    /**
     * 그림은 안 그리지만 어느 보고서를 다룬 턴인지는 남긴다 — 저장·갱신·업데이트·SQL 수정처럼
     * 한 번의 호출이 한 턴으로 서는 작업들. 이걸 안 적으면 그 턴의 상세에서 방금 다룬 보고서로
     * 건너갈 길이 없다(그 보고서를 <b>만든</b> 턴은 따로 있으므로 보고서 행으로도 못 찾는다).
     */
    public void recordSubject(String workflowId, Long reportId) {
        if (workflowId == null || workflowId.isBlank() || reportId == null) {
            return;
        }
        try {
            if (workflowRepository.recordSubjectReport(workflowId, reportId) == 0) {
                log.warn("다룬 보고서를 적을 turn 행이 없음 - workflowId={}, reportId={}", workflowId, reportId);
            }
        } catch (Exception e) {
            log.warn("보고서 좌표 기록 실패 (무시) - workflowId={}, msg={}", workflowId, e.toString());
        }
    }

    /**
     * 보고서를 저장했을 때 그 문서를 만든 턴에 적는다 — 만든 것과 다룬 것을 함께. 운영자 화면이 "이 턴이 만든 문서" 라고
     * 말하는 근거다.
     */
    public void recordMade(String workflowId, Long reportId) {
        if (workflowId == null || workflowId.isBlank() || reportId == null) {
            return;
        }
        try {
            if (workflowRepository.recordMadeReport(workflowId, reportId) == 0) {
                log.warn("만든 보고서를 적을 turn 행이 없음 - workflowId={}, reportId={}", workflowId, reportId);
            }
        } catch (Exception e) {
            log.warn("만든 보고서 기록 실패 (무시) - workflowId={}, msg={}", workflowId, e.toString());
        }
    }

}
