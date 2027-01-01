package com.daquv.quvi.service.anomaly;

import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.util.ProductZone;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/** Detection 읽기가 어느 turn 을 읽을 차례인가, 그리고 다음 훑기를 어디서 시작하는가. 저장소를 모르는 계산만 둔다. */
public final class DetectionReadPlan {

    /**
     * Detection 읽기가 읽는 turn 의 상태 — 끝난 사람 질의 전부다. 규칙 점검이 상태와 무관하게 세는 질의와 같은 묶음이어야 한다:
     * 거절되거나 실패한 탐색이 곧 데이터를 빼내려는 신호라, 완료된 turn 만 읽으면 그 신호가 읽기 기록도 '대기' 도 없이 빠진다.
     */
    public static final List<WorkflowStatus> READ_STATUSES =
            List.of(WorkflowStatus.completed, WorkflowStatus.error, WorkflowStatus.canceled);

    private DetectionReadPlan() {}

    /**
     * 읽을 차례인 turn — 끝난 순서로. 사람이 던진 것만(주인이 없는 것은 뺀다), 제외 대상과 이미 읽은 turn 은 뺀다.
     */
    public static List<Workflow> due(Collection<Workflow> candidates, Set<String> done, AnomalyRules rules) {
        return candidates.stream()
                .filter(w -> w.getUserId() != null && w.getWorkflowEnd() != null)
                .filter(w -> !rules.excludes(w.getUserId()))
                .filter(w -> !done.contains(w.getWorkflowId()))
                .sorted(Comparator.comparing(Workflow::getWorkflowEnd))
                .toList();
    }

    /**
     * 이번 훑기를 시작할 자리 — 전체 스위치가 마지막으로 켜진 시각(서버 시계로 바꾼 것)보다 앞서지 않는다. {@code cursor} 는 서버 시계다.
     */
    public static LocalDateTime readFrom(LocalDateTime cursor, AnomalyRules rules, ZoneId serverZone) {
        // 꺼진 동안의 tick 이 자리를 지금으로 밀어 두는 것만으로는 모자란다 — 한 tick 이 도는 사이에 끄고 다시 켜면 꺼진 것을 본 tick 이
        // 없고, 깨진 자리는 한정된 창으로 돌아간다. 두 길 모두 꺼져 있던 동안의 turn 을 읽게 된다.
        if (rules.getEnabledAt() == null) return cursor;
        LocalDateTime on = ProductZone.toServerClock(rules.getEnabledAt(), serverZone);
        return on.isAfter(cursor) ? on : cursor;
    }

    /**
     * 다음 훑기를 시작할 자리 — 아직 읽지 못한 가장 이른 turn 바로 앞, 없으면 지금. 1초 당기는 것은 저장 정밀도가 DBMS 마다
     * 달라서다(다시 걸리는 turn 은 이미 읽은 것으로 거른다). 뒤로 가지 않는다.
     */
    public static LocalDateTime nextCursor(LocalDateTime cursor, LocalDateTime now, Collection<LocalDateTime> undoneEnds) {
        LocalDateTime next = undoneEnds.stream().min(Comparator.naturalOrder()).map(t -> t.minusSeconds(1)).orElse(now);
        return next.isBefore(cursor) ? cursor : next;
    }
}
