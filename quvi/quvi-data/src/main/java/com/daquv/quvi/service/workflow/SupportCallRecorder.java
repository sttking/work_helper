package com.daquv.quvi.service.workflow;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.entity.SupportCallLink;
import com.daquv.quvi.repository.SupportCallLinkRepository;

import lombok.extern.slf4j.Slf4j;

/**
 * Support Call 이 어느 Workflow 와 이어지는지를 호출마다 한 행({@link SupportCallLink})으로 남긴다 — 상세가 그 turn 의 호출을
 * 모아 보이고, 호출의 상세가 대상 turn 으로 되돌아가는 근거다. 대상이 없는 호출은 행이 없다.
 *
 * <p>기록은 화면 보조라 <b>실패가 호출을 막지 않는다</b>.
 */
@Slf4j
@Service
public class SupportCallRecorder {

    /** 호출과 대상 turn 의 관계 — 끝난 turn 하나를 대상으로 불렀고, 그 turn 은 이 호출을 모른다. */
    public enum Relation { ABOUT }

    public record Subject(String workflowId, Relation relation) {}

    public record CallRef(String workflowId, Relation relation) {}

    private final SupportCallLinkRepository linkRepository;

    public SupportCallRecorder(SupportCallLinkRepository linkRepository) {
        this.linkRepository = linkRepository;
    }

    public void record(String callWorkflowId, Relation relation, String subjectWorkflowId) {
        if (blank(callWorkflowId) || blank(subjectWorkflowId) || relation == null
                || callWorkflowId.equals(subjectWorkflowId)) {
            return;
        }
        try {
            linkRepository.insert(callWorkflowId, subjectWorkflowId, relation.name());
        } catch (RuntimeException e) {
            log.warn("Support Call 대상 기록 실패 - call: {}, subject: {}, error: {}",
                    callWorkflowId, subjectWorkflowId, e.toString());
        }
    }

    @Transactional(readOnly = true)
    public Optional<Subject> subjectOf(String callWorkflowId) {
        if (blank(callWorkflowId)) {
            return Optional.empty();
        }
        return linkRepository.findByCallWorkflowId(callWorkflowId).flatMap(link -> {
            Relation relation = relationOf(link.getRelation());
            return relation == null ? Optional.empty() : Optional.of(new Subject(link.getSubjectWorkflowId(), relation));
        });
    }

    /** 이 대상에 이어진 호출. 순서는 정하지 않는다(읽는 쪽이 시작 시각으로 정렬). */
    @Transactional(readOnly = true)
    public List<CallRef> callsOf(String subjectWorkflowId) {
        if (blank(subjectWorkflowId)) {
            return List.of();
        }
        List<CallRef> refs = new ArrayList<>();
        for (SupportCallLink link : linkRepository.findBySubjectWorkflowId(subjectWorkflowId)) {
            Relation relation = relationOf(link.getRelation());
            if (relation != null) {
                refs.add(new CallRef(link.getCallWorkflowId(), relation));
            }
        }
        return refs;
    }

    public static Relation relationOf(String name) {
        if (name == null) {
            return null;
        }
        try {
            return Relation.valueOf(name.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
