package com.daquv.quvi.service.workflow;

import com.daquv.quvi.entity.Session;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.repository.SessionRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.nl2sql.AnalysisEvidenceRecorder;
import com.daquv.quvi.service.nl2sql.AnalysisEvidenceStore;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 발화가 답한 Universe. turn 하나를 읽는 창구(실행 개요·결과 행)가 모두 이 하나로 푼다 — 창구마다 다르게 풀면 한 창구에서
 * 막힌 남의 Universe 의 발화가 다른 창구로 열린다. 목록의 범위 판정({@code TraceQueryRepository})과 같은 순서다: 발화 행의
 * 것, session 의 것, 분석 근거 기록의 것, 행위자의 지금 배정.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class TurnUniverseResolver {

    private final WorkflowRepository workflowRepository;
    private final SessionRepository sessionRepository;
    private final AnalysisEvidenceStore analysisEvidenceStore;
    private final SettingService settingService;

    /** 그 사람이 지금 선 Universe 에서 답한 발화인가. 발화가 없거나 어느 쪽 Universe 든 풀리지 않으면 아니다. */
    public boolean answeredWhere(String workflowId, String userId) {
        Long mine = settingService.universeIdOf(userId);
        return mine != null && mine.equals(
                workflowRepository.findByWorkflowId(workflowId).map(this::universeOf).orElse(null));
    }

    public Long universeOf(Workflow workflow) {
        if (workflow.getUniverseId() != null) {
            return workflow.getUniverseId();
        }
        if (workflow.getSessionId() != null) {
            Long fromSession = sessionRepository.findBySessionId(workflow.getSessionId())
                    .map(Session::getUniverseId).orElse(null);
            if (fromSession != null) {
                return fromSession;
            }
        }
        return recordedOrActorUniverse(workflow);
    }

    /** 분석 근거 기록에 적힌 Universe(SQL 로 답한 turn), 없으면 행위자의 지금 배정. */
    public Long recordedOrActorUniverse(Workflow workflow) {
        Long recorded = AnalysisEvidenceRecorder.universeOf(analysisEvidenceStore.tags(workflow.getWorkflowId()));
        return recorded != null ? recorded : settingService.universeIdOf(workflow.getUserId());
    }
}
