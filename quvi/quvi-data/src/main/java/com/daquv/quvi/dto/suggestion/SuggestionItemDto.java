package com.daquv.quvi.dto.suggestion;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import com.daquv.quvi.entity.SignalKind;

/**
 * Suggestion 목록의 한 행. 검토 재료도 이 한 벌이다 — 판정은 이 화면이 아니라 agent 가 한다.
 *
 * @param sameTargetCount 같은 자리를 겨눈 미판정 후보 수(자기 포함). 정렬 키일 뿐 반영 근거가 아니다
 * @param sameTargetUsers 그 후보들을 남긴 사람 수
 * @param signals         원 turn 에 쌓인 신호를 종류별로 센 것. 새 Eval Case 에만 싣고 나머지는 빈 목록이다 — 편집
 *                        Suggestion 에서 신호는 그 turn 의 답에 붙은 것이지 고칠 정의에 붙은 것이 아니다
 * @param batchId         Batch 에 속하면 그 번호, 아니면 null
 * @param batchSize       그 Batch 가 가진 Suggestion 의 수(상태 무관). Batch 가 아니면 0
 */
public record SuggestionItemDto(
        String id,
        String workflowId,
        Suggestion.Source source,
        Suggestion.Kind kind,
        Suggestion.Action action,
        String userId,
        String tool,
        Map<String, Object> arguments,
        String place,
        String reason,
        String said,
        List<Suggestion.Line> context,
        Suggestion.Status status,
        String note,
        String decidedBy,
        LocalDateTime decidedAt,
        String appliedBranch,
        int sameTargetCount,
        int sameTargetUsers,
        List<SignalCount> signals,
        String batchId,
        int batchSize,
        LocalDateTime createdAt) {

    public record SignalCount(SignalKind kind, int count) {}

    public static SuggestionItemDto of(Suggestion c, int sameTargetCount, int sameTargetUsers,
                                       List<SignalCount> signals, String batchId, int batchSize) {
        return new SuggestionItemDto(c.id(), c.workflowId(), c.source(), c.kind(), c.action(), c.userId(), c.tool(),
                c.arguments(), c.place(), c.reason(), c.said(), c.context(), c.status(), c.note(), c.decidedBy(),
                c.decidedAt(), c.appliedBranch(), sameTargetCount, sameTargetUsers, signals, batchId, batchSize, c.createdAt());
    }
}
