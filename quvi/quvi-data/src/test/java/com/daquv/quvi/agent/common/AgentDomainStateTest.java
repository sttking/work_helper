package com.daquv.quvi.agent.common;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.agent.common.AgentState;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — `AgentDomainState` default 메서드의 tool call 집계 로직:
 *          tool history 의 각 JSON entry 에서 `tool` 필드 추출 → 카운트 + 한국어 요약
 *          ("ExecuteSql 3회, GetTableSchema 1회"). **잘못된 JSON 항목 하나가 전체 집계를 깨지
 *          않음** (try-catch skip — fail-soft). `AxisEvaluator` 의 perToolMax 계산 입력으로
 *          사용 — 본 집계가 잘못되면 eval process axis 평가 회귀.
 *
 *          <p>구체 domain state 로 `AgentState` 를 사용하지만, 검증 대상은 interface 에
 *          위임된 공통 로직.
 *          (CLAUDE.md `Testing > Test purpose`)
 */
class AgentDomainStateTest {

    @Test
    @DisplayName("빈 history → 빈 Map")
    void emptyHistoryReturnsEmptyMap() {
        AgentState state = new AgentState();
        state.setToolHistory(List.of());

        assertThat(state.getToolCallCounts()).isEmpty();
        assertThat(state.getToolExecutionCounts()).isEqualTo("없음");
    }

    @Test
    @DisplayName("정상 JSON tool call → tool name별 횟수 집계")
    void normalToolCallsAggregated() {
        AgentState state = new AgentState();
        state.setToolHistory(List.of(
                entry("{\"tool\":\"ExecuteSql\"}"),
                entry("{\"tool\":\"ExecuteSql\"}"),
                entry("{\"tool\":\"GetTableSchema\"}"),
                entry("{\"tool\":\"ExecuteSql\"}")));

        Map<String, Integer> counts = state.getToolCallCounts();
        assertThat(counts).containsEntry("ExecuteSql", 3).containsEntry("GetTableSchema", 1);
        assertThat(state.getToolExecutionCounts())
                .isEqualTo("ExecuteSql 3회, GetTableSchema 1회");
    }

    @Test
    @DisplayName("잘못된 JSON 항목은 무시하고 나머지 집계 계속")
    void invalidJsonIgnored() {
        AgentState state = new AgentState();
        state.setToolHistory(List.of(
                entry("not-json"),
                entry("{\"tool\":\"ExecuteSql\"}"),
                entry("{ malformed"),
                entry("{\"tool\":\"ExecuteSql\"}")));

        Map<String, Integer> counts = state.getToolCallCounts();
        assertThat(counts).containsEntry("ExecuteSql", 2);
        assertThat(counts).hasSize(1);
    }

    @Test
    @DisplayName("null history → 빈 Map (방어적 동작)")
    void nullHistoryReturnsEmpty() {
        AgentState state = new AgentState();
        state.setToolHistory(null);

        assertThat(state.getToolCallCounts()).isEmpty();
        assertThat(state.getToolExecutionCounts()).isEqualTo("없음");
    }

    private ToolHistoryEntry entry(String toolCallJson) {
        return new ToolHistoryEntry("reasoning", toolCallJson, "response");
    }
}
