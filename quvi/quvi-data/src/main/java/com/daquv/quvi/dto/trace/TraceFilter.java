package com.daquv.quvi.dto.trace;

import com.daquv.quvi.entity.WorkflowType;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 운영자 콘솔 발화 이력의 공통 필터. session 축과 발화 축이 같은 입력 모델을 쓰고, 각 축이
 * 어느 컬럼으로 해석하는지만 다르다(질문·시작시각·상태가 축마다 다른 자리에 산다).
 *
 * <p>계약: 모든 필드가 null 이면 "거르지 않는다"다. {@code status} 는 축에 따라 해석되는
 * enum 이 달라 문자열로 받고, 어느 축의 enum 에도 없는 값은 <b>조용히 무시</b>한다 —
 * 옛 링크의 죽은 상태값 때문에 목록이 빈 채로 나오지 않게.
 * {@code workflowType} 과 {@code hasSignal} 은 발화 축에서만 쓰인다(session 엔 그 축이 없다).
 * Universe 는 필터가 아니라 신원에서 나온다 — 요청이 Universe 를 골라도 받지 않는다.
 */
public record TraceFilter(
        String userId,
        String question,
        LocalDateTime startFrom,
        LocalDateTime startTo,
        String status,
        String workflowType,
        /** 재검토 표식이 붙은 발화만 — false 면 거르지 않는다(표식 없는 것만 보는 축은 없다). */
        boolean hasSignal,
        /** {@code userId} 를 조각이 아니라 정확히 그 id 하나로 — 분석 근거 모아 보기에서 계정을 골라 넘어올 때. */
        boolean exactUser,
        /** 분석 근거 화면과 같은 channel 값(발화 행의 진입 유형·session 유무). 발화 축에만 있다. */
        String channel,
        /** 분석 근거 모아 보기의 질문 묶음 키. 발화 축에만 있다. */
        String group,
        /** 그 대화(session) 하나의 발화만 — 정확히 그 id. 발화 축에만 있다(session 축은 행 자체가 session 이다). */
        String sessionId,
        /** 끝난 turn 에 남은 분석 의도 판정 중 받을 것 — 비면 거르지 않는다. 판정이 남지 않은 발화는 어떤 값에도 잡히지 않는다. 발화 축에만 있다. */
        List<String> analysisIntents,
        /** 분석 근거 기록에 이 Semantic Layer 항목이 남은 발화만 — null 이면 거르지 않는다. 발화 축에만 있다. */
        EvidenceItem evidenceItem) {

    // 북마크한 옛 Trace 주소의 type=AGENT_TEST 도 지금 진입 유형(EVAL)으로 건다.
    public TraceFilter {
        workflowType = WorkflowType.current(workflowType);
        channel = WorkflowType.current(channel);
    }

    /**
     * 분석 근거 기록의 항목 하나 — 기록 시점의 이름·본문으로 짚는다(오늘의 Semantic Layer 로 다시 풀지 않는다).
     *
     * @param kind  {@code M}·{@code E}·{@code J} ({@code AnalysisEvidenceRecorder.KIND_*})
     * @param stage {@code used} 면 그 답의 SQL 이 쓴 것만, {@code candidate} 면 후보로 오르고 어느 SQL 도 쓰지 않은 것만, null 이면 둘 다
     */
    public record EvidenceItem(String kind, String key, String stage) {
    }

    public TraceFilter(String userId, String question, LocalDateTime startFrom, LocalDateTime startTo,
                       String status, String workflowType, boolean hasSignal, boolean exactUser, String channel,
                       String group, String sessionId, List<String> analysisIntents) {
        this(userId, question, startFrom, startTo, status, workflowType, hasSignal, exactUser, channel, group,
                sessionId, analysisIntents, null);
    }

    public TraceFilter(String userId, String question, LocalDateTime startFrom, LocalDateTime startTo,
                       String status, String workflowType, boolean hasSignal) {
        this(userId, question, startFrom, startTo, status, workflowType, hasSignal, false, null, null, null, null);
    }

    public TraceFilter(String userId, String question, LocalDateTime startFrom, LocalDateTime startTo,
                       String status, String workflowType, boolean hasSignal, boolean exactUser, String channel,
                       String group, String sessionId) {
        this(userId, question, startFrom, startTo, status, workflowType, hasSignal, exactUser, channel, group,
                sessionId, null);
    }

    public TraceFilter(String userId, String question, LocalDateTime startFrom, LocalDateTime startTo,
                       String status, String workflowType, boolean hasSignal, boolean exactUser, String channel,
                       String group) {
        this(userId, question, startFrom, startTo, status, workflowType, hasSignal, exactUser, channel, group, null, null);
    }

    public boolean hasUserId() { return userId != null && !userId.isBlank(); }
    public boolean hasQuestion() { return question != null && !question.isBlank(); }
    public boolean hasWorkflowType() { return workflowType != null && !workflowType.isBlank(); }
    public boolean hasChannel() { return channel != null && !channel.isBlank(); }
    public boolean hasGroup() { return group != null && !group.isBlank(); }
    public boolean hasSessionId() { return sessionId != null && !sessionId.isBlank(); }
    public boolean hasAnalysisIntents() { return analysisIntents != null && !analysisIntents.isEmpty(); }
    public boolean hasEvidenceItem() { return evidenceItem != null; }
}
