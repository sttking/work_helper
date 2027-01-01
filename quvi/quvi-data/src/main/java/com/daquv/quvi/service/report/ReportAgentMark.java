package com.daquv.quvi.service.report;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.repository.ReportRepository;

import lombok.RequiredArgsConstructor;

/**
 * 보고서를 에이전트가 저장했다는 표시 — 에이전트가 덮어써도 되는 보고서와 사람이 만든 보고서를 가른다. 표시는 저장한 Conversation Trigger
 * 를 들고, Trigger 가 아닌 turn 이 저장했으면 Trigger 가 비어 있다. 표시가 없으면 사람이 만든 보고서다. 표시는 보고서 행의 컬럼이라
 * 보고서와 함께 지워진다.
 */
@Service
@RequiredArgsConstructor
public class ReportAgentMark {

    private final ReportRepository repository;

    /** @param triggerId 저장한 Conversation Trigger. null 이면 Trigger 가 아닌 turn */
    @Transactional
    public void mark(Long reportId, String triggerId) {
        String trigger = triggerId == null || triggerId.isBlank() ? null : triggerId;
        repository.setAgentSaved(reportId, Boolean.TRUE, trigger);
    }

    @Transactional(readOnly = true)
    public boolean isMarked(Long reportId) {
        return repository.countAgentSaved(reportId, Boolean.TRUE) > 0;
    }

    /** 그 Trigger 가 마지막으로 저장한 보고서 — 없으면 null. 지운 보고서는 표시도 함께 지워져 있어 나오지 않는다. */
    @Transactional(readOnly = true)
    public Long latestOf(String triggerId) {
        if (triggerId == null || triggerId.isBlank()) {
            return null;
        }
        return repository.latestAgentSaveOf(triggerId);
    }
}
