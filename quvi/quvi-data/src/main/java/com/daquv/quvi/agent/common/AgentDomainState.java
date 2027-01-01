package com.daquv.quvi.agent.common;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.daquv.quvi.dto.agent.UserQuestion;
import com.daquv.quvi.i18n.UiLanguage;
import com.daquv.quvi.service.agentcustomcontext.CustomMemory;
import com.daquv.quvi.service.agentcustomcontext.SkillCatalogs;
import com.daquv.quvi.dto.tool.ConversationMessage;
import com.daquv.quvi.service.tool.ToolCallState;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;

/**
 * Tool-calling 에이전트 domain state 의 공통 contract.
 *
 * <p>모든 domain state ({@link com.daquv.quvi.agent.nl2sql.Nl2sqlAgentState},
 * {@link com.daquv.quvi.agent.common.AgentState} 등) 는 이 interface 를 구현하여 루프 인프라
 * ({@link ToolCallingAgentContext}) 에 대한 단일 접근점을 제공한다.
 *
 * <p>{@link #agentContext()} 만이 필수 구현이며, 나머지 default 메서드들은 cross-cutting
 * convenience 다 — 모두 {@code agentContext()} 로 라우팅된다. domain state 가
 * {@code @Delegate ToolCallingAgentContext} 패턴으로 동일 메서드를 자체 보유하면
 * 구체 메서드가 default 보다 우선한다 (Java 언어 규칙).
 *
 */
public interface AgentDomainState extends ToolCallState {

    /**
     * 이 state 의 루프 인프라 컨텍스트. 모든 cross-cutting 접근의 단일 진실 소스.
     */
    ToolCallingAgentContext agentContext();

    // ===== Cross-cutting convenience methods (default: route via agentContext()) =====

    default String getWorkflowId() {
        return agentContext().getWorkflowId();
    }

    /** 이 state 가 속한 대화. 대화에 묶이지 않으면 null. */
    default String getSessionId() {
        return null;
    }

    /**
     * 이 호출을 부른 쪽이 quvi 밖의 agent 인가(MCP) — 그러면 사람에게 무엇을 그릴 화면이 quvi-data 에 없고, 사람과의 대화는 그 agent 가
     * 한다.
     */
    default boolean outsideAgentCalls() {
        return false;
    }

    default String getNodeId() {
        return agentContext().getNodeId();
    }

    default String getWorkflowType() {
        return agentContext().getWorkflowType();
    }

    /** config tenant 키(quvi_user PK). semantic-layer/DB 조회·domain 격리용. common 모드에서 tenant 로 collapse 가능 — MCP 인증엔 {@link #getActingUserId()} 사용. */
    default String getUserId() {
        return agentContext().getUserId();
    }

    /** 인증된 실제 행위자(resource owner). MCP per-user OAuth grant 선택 전용 — tenant collapse 되는 {@link #getUserId()}와 구분(2026-06-08 유출 회귀). */
    default String getActingUserId() {
        return agentContext().getActingUserId();
    }

    /** 사람에게 쓰는 문장의 언어. null 이면 한국어. */
    default UiLanguage getUiLanguage() {
        return agentContext().getUiLanguage();
    }

    // ===== custom context (거처는 agentContext, domain state 는 여기로 본다) =====

    default List<CustomMemory> getCustomMemories() {
        return agentContext().getCustomMemories();
    }

    default void setCustomMemories(List<CustomMemory> memories) {
        agentContext().setCustomMemories(memories);
    }

    default List<SkillCatalogs.Skill> getSkills() {
        return agentContext().getSkills();
    }

    default void setSkills(List<SkillCatalogs.Skill> skills) {
        agentContext().setSkills(skills);
    }

    default Set<String> getLoadedSkills() {
        return agentContext().getLoadedSkills();
    }

    default Set<CustomMemory> getInjectedMemories() {
        return agentContext().getInjectedMemories();
    }

    default boolean loadSkillIfAbsent(String name) {
        return agentContext().loadSkillIfAbsent(name);
    }

    default String getCurrentTool() {
        return agentContext().getCurrentTool();
    }

    default void setCurrentTool(String tool) {
        agentContext().setCurrentTool(tool);
    }

    default String getCurrentToolCallId() {
        return agentContext().getCurrentToolCallId();
    }

    default void setCurrentToolCallId(String id) {
        agentContext().setCurrentToolCallId(id);
    }

    default String getFinalAnswer() {
        return agentContext().getFinalAnswer();
    }

    default void setFinalAnswer(String answer) {
        agentContext().setFinalAnswer(answer);
    }

    default String getErrorAnswer() {
        return agentContext().getErrorAnswer();
    }

    default void setErrorAnswer(String error) {
        agentContext().setErrorAnswer(error);
    }

    default List<UserQuestion> getPendingQuestions() {
        return agentContext().getPendingQuestions();
    }

    default void setPendingQuestions(List<UserQuestion> questions) {
        agentContext().setPendingQuestions(questions);
    }

    default List<ConversationMessage> getConversationMessages() {
        return agentContext().getConversationMessages();
    }

    default void addConversationMessage(ConversationMessage message) {
        agentContext().addConversationMessage(message);
    }

    /**
     * 이 실행이 읽는 Semantic Layer version. 계약: 모르면 null — version 에 사는 값(Tool Tuning)을 적용하지 않는다.
     * 자기 필드로 가진 state 는 getter 가 이 default 를 대신한다.
     */
    default Long getVersionId() {
        return null;
    }

    default List<ToolHistoryEntry> getToolHistory() {
        return agentContext().getToolHistory();
    }

    default void addToolHistory(String reasoning, String toolCall, String toolResponse) {
        agentContext().addToolHistory(reasoning, toolCall, toolResponse);
    }

    /** 정책이 막은 호출 시도 — 실행 열에는 넣지 않는다 ({@link RefusedToolCall}). */
    default List<RefusedToolCall> getRefusedToolCalls() {
        return agentContext().getRefusedToolCalls();
    }

    default void addRefusedToolCall(String toolCall, String reasonCode) {
        agentContext().addRefusedToolCall(toolCall, reasonCode);
    }

    /**
     * 앱 내부 구간 1회의 소요시간을 누적 (진단 전용). 구간 이름은 {@link StageTiming} 상수.
     * 구간끼리 겹치지 않게 잡을 것 — 겹치면 합이 부풀어 판독을 되레 가린다.
     */
    default void recordStage(String stage, long elapsedMs) {
        agentContext().recordStage(stage, elapsedMs);
    }

    /** 느린 구간이 앞에 오는 스냅샷. */
    default List<StageTiming> stageTimings() {
        return agentContext().stageTimings();
    }

    // ===== Tool-history aggregation (domain 공용) =====

    /**
     * toolHistory를 tool name별 호출 횟수 Map으로 집계 (Workflow 전체 누적).
     * 파싱 실패한 항목은 무시 (잘못된 JSON 하나로 전체 집계 깨지지 않도록).
     */
    default Map<String, Integer> getToolCallCounts() {
        return getToolCallCountsSince(0);
    }

    /**
     * {@code startIndex} 뒤에 쌓인 기록만 집계한다 — 한 <b>호출</b>이 만든 것을 그 호출의 것으로
     * 귀속시키는 창.
     *
     * <p>resume 은 캐시된 같은 state 를 되살려 이 리스트를 이어 쓴다. 0 부터 세면 재개 턴이 ReQuestion
     * 턴의 호출까지 자기 것으로 보고하므로, 턴 단위 판정(도구 한도)과 턴별 합계가 함께 부풀어 오른다.
     *
     * @param startIndex 이 호출 시작 시점의 {@code toolHistory} 크기. 범위 밖 값은 clamp.
     */
    default Map<String, Integer> getToolCallCountsSince(int startIndex) {
        List<ToolHistoryEntry> toolHistory = getToolHistory();
        if (toolHistory == null || toolHistory.isEmpty()) {
            return Map.of();
        }
        int from = Math.min(Math.max(startIndex, 0), toolHistory.size());

        Map<String, Integer> counts = new HashMap<>();
        for (ToolHistoryEntry entry : toolHistory.subList(from, toolHistory.size())) {
            String tool = AgentDomainStateInternal.extractToolName(entry.getToolCall());
            if (tool != null) {
                counts.merge(tool, 1, Integer::sum);
            }
        }
        return counts;
    }

    default String getToolExecutionCounts() {
        Map<String, Integer> toolCounts = getToolCallCounts();
        if (toolCounts.isEmpty()) {
            return "없음";
        }
        return toolCounts.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByKey())
                .map(entry -> entry.getKey() + " " + entry.getValue() + "회")
                .collect(Collectors.joining(", "));
    }

    /**
     * node/최종 state 저장 시 DB에 쓸 필드를 Map 으로 반환. <b>{@link SaveStateUtils} 는 최종 state 에 {@code toolHistory} 만
     * 더한다</b> — {@code errorAnswer}·{@code currentTool}·{@code toolCalls} 같은 칸이 필요한 domain 은 여기서 직접 싣는다.
     * 칸이 상태마다 다르다(Nl2sql 은 {@code errorAnswer}, Orchestrator 는 {@code currentTool}·{@code toolCalls}, 운영자 agent 는 셋 다).
     */
    Map<String, Object> toPersistedStateMap();

    /**
     * 이 iteration 의 tool 결과들 뒤에 붙일 메시지를 꺼낸다(꺼내면 비워진다). tool 결과는 글만 싣는 provider 가
     * 있어, 그림처럼 거기 못 싣는 것은 handler 가 여기에 맡기고 node 가 결과를 다 붙인 뒤 user 메시지로 잇는다.
     */
    default List<ConversationMessage> drainFollowUpMessages() {
        return List.of();
    }
}

/**
 * Package-private helper — interface default 메서드에서 static state(JsonMappers)에 접근하기 위한 분리.
 */
@Slf4j
final class AgentDomainStateInternal {
    private static final ObjectMapper OBJECT_MAPPER = JsonMappers.DEFAULT;

    private AgentDomainStateInternal() {}

    @SuppressWarnings("unchecked")
    static String extractToolName(String toolCallJson) {
        if (toolCallJson == null || toolCallJson.isBlank()) return null;
        try {
            Map<String, Object> map = OBJECT_MAPPER.readValue(toolCallJson, Map.class);
            Object tool = map.get("tool");
            return tool != null ? tool.toString() : null;
        } catch (Exception e) {
            // null 은 "툴 없음" 도 뜻한다 — 깨진 JSON 이면 그 사실이 구분돼야 한다.
            log.debug("toolCall JSON 파싱 실패 — 툴 이름 미상: {}", e.toString());
            return null;
        }
    }
}
