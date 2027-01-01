package com.daquv.quvi.service.issue;

import com.daquv.quvi.entity.Issue;
import com.daquv.quvi.entity.IssueEvent;
import com.daquv.quvi.entity.IssueEventType;
import com.daquv.quvi.entity.IssueLink;
import com.daquv.quvi.entity.IssueLinkType;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.repository.IssueEventRepository;
import com.daquv.quvi.repository.IssueLinkRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.issue.IssueService.Actor;
import com.daquv.quvi.service.workflow.TurnAccess;

import java.time.LocalDateTime;

import static com.daquv.quvi.service.issue.IssueService.DETAIL_MAX;
import static com.daquv.quvi.service.issue.IssueService.REF_MAX;
import static com.daquv.quvi.service.issue.IssueService.cutColumn;
import static com.daquv.quvi.service.issue.IssueService.trim;

/**
 * {@link IssueService} 와 {@link QuFeedThreadService} 가 함께 쓰는 줄·연결 쓰기 — 줄 하나를 남기는 모양을 한 곳에 둔다.
 * 트랜잭션은 부른 쪽의 것이다.
 */
final class IssueRecorder {

    private final IssueEventRepository eventRepository;
    private final IssueLinkRepository linkRepository;
    private final WorkflowRepository workflowRepository;
    private final TurnAccess turnAccess;

    IssueRecorder(IssueEventRepository eventRepository, IssueLinkRepository linkRepository,
                  WorkflowRepository workflowRepository, TurnAccess turnAccess) {
        this.eventRepository = eventRepository;
        this.linkRepository = linkRepository;
        this.workflowRepository = workflowRepository;
        this.turnAccess = turnAccess;
    }

    IssueEvent record(Issue issue, Actor actor, IssueEventType type, String detail) {
        return record(issue, actor, type, detail, null);
    }

    IssueEvent record(Issue issue, Actor actor, IssueEventType type, String detail, LocalDateTime at) {
        return eventRepository.save(IssueEvent.builder()
                .issueId(issue.getIssueId())
                .type(type)
                .actorId(actor.userId())
                .viaAgent(actor.viaAgent())
                .detail(cutColumn(detail, DETAIL_MAX))
                .createdAt(at)
                .build());
    }

    void linkTrace(Issue issue, String workflowId) {
        if (readersSee(issue.getUniverseId(), workflowId)) {
            linkRepository.save(IssueLink.builder().issueId(issue.getIssueId())
                    .type(IssueLinkType.TRACE).refId(trim(workflowId)).build());
        }
    }

    boolean readersSee(Long universeId, String workflowId) {
        Workflow turn = turnOf(workflowId);
        return turn != null && turnAccess.readersIn(universeId, turn);
    }

    Workflow turnOf(String workflowId) {
        String id = trim(workflowId);
        return id == null || id.length() > REF_MAX ? null : workflowRepository.findByWorkflowId(id).orElse(null);
    }

    static String linkDetail(IssueLinkType type, String ref, String label) {
        return type.name() + ":" + ref + (label == null ? "" : " " + label);
    }
}
