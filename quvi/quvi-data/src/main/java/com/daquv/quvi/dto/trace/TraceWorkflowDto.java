package com.daquv.quvi.dto.trace;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 발화(turn) 한 줄. {@code inputQuestion}·{@code signals}·{@code failure} 는 발화 행에 없어 따로 채워진다. {@code failure} 는
 * error 로 끝난 발화에만 서고, 사유 기록이 없는 옛 발화는 null 이다.
 *
 * <p>{@code children} 는 이 발화가 띄운 하위 발화(AskData 로 맡긴 질문)이고 목록 응답에서만 채워진다 — 하위 자신의
 * {@code children} 는 비어 있다. {@code parentWorkflowId} 는 하위 쪽에서만 채워진다.
 */
public record TraceWorkflowDto(
        String workflowId,
        String workflowType,
        String userId,
        LocalDateTime workflowStart,
        LocalDateTime workflowEnd,
        String workflowStatus,
        String inputQuestion,
        List<String> signals,
        WorkflowFailure failure,
        String parentWorkflowId,
        List<TraceWorkflowDto> children) {

    public TraceWorkflowDto {
        signals = signals == null ? List.of() : signals;
        children = children == null ? List.of() : children;
    }

    public TraceWorkflowDto(String workflowId, String workflowType, String userId, LocalDateTime workflowStart,
                            LocalDateTime workflowEnd, String workflowStatus, String inputQuestion,
                            List<String> signals) {
        this(workflowId, workflowType, userId, workflowStart, workflowEnd, workflowStatus, inputQuestion,
                signals, null, null, null);
    }

    public TraceWorkflowDto withSpawn(String parentWorkflowId, List<TraceWorkflowDto> children) {
        return new TraceWorkflowDto(workflowId, workflowType, userId, workflowStart, workflowEnd, workflowStatus,
                inputQuestion, signals, failure, parentWorkflowId, children);
    }
}
