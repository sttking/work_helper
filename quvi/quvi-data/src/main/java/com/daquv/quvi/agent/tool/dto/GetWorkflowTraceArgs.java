package com.daquv.quvi.agent.tool.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/**
 * getWorkflowTrace 인자. {@code resume} 은 앞선 응답의 {@code next} 를 그대로 돌려 이어 읽는 값이다. 한 호출의 양은
 * 호출자가 정하지 않는다 — 모델 창의 몫이다. 값의 범위 검사는 handler 가 한다.
 *
 * <p>{@code view} 가 trace(기본)가 아니면 Trace 의 발화 상세가 읽는 것이라 그 view 가 받는 칸만 받는다.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record GetWorkflowTraceArgs(
    String workflowId,
    String node,
    List<String> llmCalls,
    List<String> parts,
    Prompt prompt,
    List<String> output,
    Resume resume,
    Boolean retrieval,
    String view,
    String nodeId,
    String field,
    Boolean byField,
    Integer offset
) {
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Prompt(String messages, List<String> role, List<String> include) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Resume(String llmCallId, String item, Integer offset) {}
}
