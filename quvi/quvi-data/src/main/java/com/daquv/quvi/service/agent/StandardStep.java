package com.daquv.quvi.service.agent;

import com.daquv.quvi.agent.common.LoopGuard;
import com.daquv.quvi.dto.tool.ResponseFormatDto;
import com.daquv.quvi.dto.tool.ToolDefinition;
import com.daquv.quvi.entity.NodeType;

import java.util.List;

public record StandardStep(
        NodeType nodeType,
        String systemPromptContent,
        String userPromptContent,
        List<ToolDefinition> toolDefinitions,
        ResponseFormatDto responseFormat,
        // node 별 agent 루프 상한 override. null = 그 node 종류의 기본 상한 사용 (loop node 만 소비).
        Integer maxIterations,
        // node 별 같은 호출 반복 상한 override. null = 기본값 사용 (tool-calling node 가 소비).
        Integer maxRepeatedFailures,
        // tool 호출들을 함께 실행하는가 (tool-calling node 만 소비).
        boolean concurrentToolExecution,
        // 헛도는 낌새 경고의 횟수. LoopGuard.OFF = 끔 (tool-calling node 가 소비).
        LoopGuard loopGuard,
        // 이 node 가 정의째 싣는 tool 이름 override. null = seed manifest 를 따른다 (tool-calling node 만 소비).
        List<String> residentTools,
        // Decision Node 의 판정 방식(NodeOverride#DECISION_MODE_*)과 쓸 Decision Head 의 id. null = 생성 (Decision Node 만 소비).
        String decisionMode,
        Long decisionHeadId,
        // Linking Decision Node 가 head 로 고를 때의 Threshold. null = 그 head 의 Training Run 이 정한 기본(Linking node 만 소비).
        Double decisionThreshold
) {
    public StandardStep(NodeType nodeType, String systemPromptContent, String userPromptContent,
            List<ToolDefinition> toolDefinitions,
            ResponseFormatDto responseFormat, Integer maxIterations,
            Integer maxRepeatedFailures, boolean concurrentToolExecution, LoopGuard loopGuard,
            List<String> residentTools, String decisionMode, Long decisionHeadId) {
        this(nodeType, systemPromptContent, userPromptContent, toolDefinitions,
                responseFormat, maxIterations, maxRepeatedFailures, concurrentToolExecution,
                loopGuard, residentTools, decisionMode, decisionHeadId, null);
    }

    public StandardStep(NodeType nodeType, String systemPromptContent, String userPromptContent,
            List<ToolDefinition> toolDefinitions,
            ResponseFormatDto responseFormat, Integer maxIterations,
            Integer maxRepeatedFailures, boolean concurrentToolExecution, LoopGuard loopGuard,
            List<String> residentTools) {
        this(nodeType, systemPromptContent, userPromptContent, toolDefinitions,
                responseFormat, maxIterations, maxRepeatedFailures, concurrentToolExecution,
                loopGuard, residentTools, null, null);
    }

    public StandardStep(NodeType nodeType, String systemPromptContent, String userPromptContent,
            List<ToolDefinition> toolDefinitions,
            ResponseFormatDto responseFormat, Integer maxIterations,
            Integer maxRepeatedFailures, boolean concurrentToolExecution) {
        this(nodeType, systemPromptContent, userPromptContent, toolDefinitions,
                responseFormat, maxIterations, maxRepeatedFailures, concurrentToolExecution,
                LoopGuard.OFF, null);
    }
}
