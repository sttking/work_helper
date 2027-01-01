package com.daquv.quvi.service.workflow;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.TextStoreService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 철회된 turn — 사용자가 옛 질문을 고치면서 그 지점부터 아래를 걷어낸 자취.
 *
 * <p>철회는 <b>숨김이지 소거가 아니다</b>. 실행 이력도 node 도 발화 기록도 그대로 남고, 효과는 두
 * 곳에서만 난다: 다음 turn 의 프롬프트 맥락에서 빠지고, 그 사람의 대화 화면에서 빠진다. 운영자
 * 판독은 영향받지 않는다. 표시는 turn 행의 철회 시각과 질문만 남긴 표시다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TurnRetractionService {

    private final WorkflowRepository workflowRepository;

    /**
     * @param cutAt 이 시각 이후에 시작된 turn 을 전부 철회한다. <b>경계는 포함</b>이다 — 끊는 기준이
     *              되는 사용자 발화는 그 turn 의 실행보다 먼저 기록되므로(발화 저장 → 실행 시작),
     *              기준 발화 자신의 turn 이 창 안에 들어와야 맞다.
     * @return 이번 호출이 새로 철회한 turn 수. 이미 철회된 turn 은 다시 표시하지 않는다 —
     *         두 번 눌러도 최초 철회 시각이 남는다.
     */
    @Transactional
    public int retractFrom(String sessionId, LocalDateTime cutAt) {
        if (sessionId == null || sessionId.isBlank() || cutAt == null) {
            return 0;
        }
        List<String> ids = new ArrayList<>();
        for (Workflow w : workflowRepository.findBySessionIdOrderByWorkflowStartAsc(sessionId)) {
            LocalDateTime start = w.getWorkflowStart();
            if (start != null && !start.isBefore(cutAt)) {
                ids.add(w.getWorkflowId());
            }
        }
        if (ids.isEmpty()) {
            return 0;
        }
        LocalDateTime now = LocalDateTime.now();
        int marked = 0;
        for (List<String> chunk : chunks(ids)) {
            // 앞서 질문만 남기고 물러난 turn 이 이번 창 안이면 이제 통째로 물러난다.
            workflowRepository.clearRetractedKeepsQuestion(chunk);
            marked += workflowRepository.markRetracted(chunk, now);
        }
        if (marked > 0) {
            log.info("turn 철회 - sessionId={}, cutAt={}, turns={}", sessionId, cutAt, marked);
        }
        return marked;
    }

    /**
     * 그 시각에 남은 사용자 발화가 어느 turn 의 안쪽 말(되물음에 답한 말·보탠 말)이면 그 turn 을 질문만 남기고 철회한다.
     *
     * <p>{@link #retractFrom} 의 창은 기준 발화 이후에 <b>시작된</b> turn 만 담는데, 안쪽 말은 제 turn 이 시작된 뒤에
     * 기록된다(재개된 turn 은 처음 시작 시각을 지니고, 보탠 말은 turn 이 끝날 때 남는다). 그 turn 을 두면 화면에서 잘려
     * 나간 답이 맥락에 남고, 통째로 철회하면 화면에 남은 질문이 맥락에서 빠진다 — 그래서 질문은 남기고 나머지(되물음·보탠
     * 말·답)만 거둔다.
     *
     * @param nextAt               대화에서 그 발화 바로 다음 발화의 시각. 마지막 발화면 null
     * @param followsUserUtterance 대화에서 그 발화 바로 앞이 사용자 발화인가 — 앞 발화가 없거나 답이면 false
     * @return 이번 호출이 새로 철회한 turn 수(0 또는 1)
     */
    @Transactional
    public int retractOwningTurn(String sessionId, LocalDateTime utteredAt, LocalDateTime nextAt,
                                 boolean followsUserUtterance) {
        Workflow owner = owningTurn(sessionId, utteredAt, nextAt, followsUserUtterance);
        if (owner == null
                || workflowRepository.markRetractedKeepingQuestion(owner.getWorkflowId(), LocalDateTime.now()) == 0) {
            return 0;
        }
        log.info("turn 질문만 남기고 철회 - sessionId={}, workflowId={}", sessionId, owner.getWorkflowId());
        return 1;
    }

    /**
     * 그 발화가 속한 turn — 여는 말이거나 turn 을 열지 못한 말이면 null 이다.
     *
     * <p>여는 말이면 제 turn 이 그 뒤, 다음 발화보다 먼저 시작한다(발화 저장 → 실행 시작 → 답 저장). 그런 turn 이 없고 앞에
     * 철회되지 않은 turn 이 있으면, 그 turn 이 발화 때 아직 돌거나 기다리는 중이었으면 그 turn 에 속한 말(되물음에 답한 말)이다.
     * 이미 끝났으면 보탠 말일 때만 그 turn 에 속한다 — 보탠 말은 turn 이 끝난 뒤 답 바로 앞에, 그 turn 의 질문이나 되물음에 답한
     * 말에 이어 기록된다. 답에 이어 온 말은 막 보낸 질문이거나 turn 이 서기 전에 거절된 질문(Guardrail 의 Block 등)이라 어느
     * turn 에도 속하지 않는다.
     */
    @Transactional(readOnly = true)
    Workflow owningTurn(String sessionId, LocalDateTime utteredAt, LocalDateTime nextAt,
                        boolean followsUserUtterance) {
        List<Workflow> turns = workflowRepository.findBySessionIdOrderByWorkflowStartAsc(sessionId);
        for (Workflow w : turns) {
            LocalDateTime start = w.getWorkflowStart();
            if (start != null && !start.isBefore(utteredAt) && (nextAt == null || !start.isAfter(nextAt))) {
                return null;
            }
        }
        // 철회된 turn 은 맥락에 없다 — 질문을 고치며 멈춘 turn 이 아직 도는 중이어도 고친 말을 그 turn 에 묶지 않는다.
        List<Workflow> earlier = turns.stream()
                .filter(w -> w.getWorkflowStart() != null && w.getWorkflowStart().isBefore(utteredAt))
                .toList();
        Set<String> retracted = retractedAmong(earlier.stream().map(Workflow::getWorkflowId).toList());
        Workflow before = null;
        for (Workflow w : earlier) {
            if (!retracted.contains(w.getWorkflowId())) {
                before = w;
            }
        }
        if (before == null) {
            return null;
        }
        LocalDateTime end = before.getWorkflowEnd();
        if (end == null || end.isAfter(utteredAt)) {
            return before;
        }
        // 다음 발화의 시각만 보고 앞 turn 에 묶으면 거절된 질문을 고칠 때 앞 turn 의 답이 맥락에서 빠지는데, 화면은 그 답을 그대로 보인다.
        return nextAt != null && followsUserUtterance ? before : null;
    }

    @Transactional(readOnly = true)
    public Set<String> retractedAmong(List<String> workflowIds) {
        return idsAmong(workflowIds, workflowRepository::findRetractedIdsAmong);
    }

    @Transactional(readOnly = true)
    public boolean isRetracted(String workflowId) {
        return workflowId != null && !retractedAmong(List.of(workflowId)).isEmpty();
    }

    @Transactional(readOnly = true)
    public Set<String> questionKeptAmong(List<String> workflowIds) {
        return idsAmong(workflowIds, workflowRepository::findRetractedKeepingQuestionIdsAmong);
    }

    private static Set<String> idsAmong(List<String> workflowIds, Function<List<String>, List<String>> query) {
        if (workflowIds == null || workflowIds.isEmpty()) {
            return Collections.emptySet();
        }
        Set<String> found = new HashSet<>();
        for (List<String> chunk : chunks(workflowIds)) {
            found.addAll(query.apply(chunk));
        }
        return found;
    }

    // IN 목록의 길이를 DBMS 한도(Oracle 1000) 아래로 둔다.
    private static List<List<String>> chunks(List<String> ids) {
        List<List<String>> out = new ArrayList<>();
        for (int i = 0; i < ids.size(); i += TextStoreService.IN_CHUNK) {
            out.add(ids.subList(i, Math.min(i + TextStoreService.IN_CHUNK, ids.size())));
        }
        return out;
    }
}
