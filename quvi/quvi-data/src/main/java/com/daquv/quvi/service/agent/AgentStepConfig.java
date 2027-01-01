package com.daquv.quvi.service.agent;

import com.daquv.quvi.dto.tool.ResponseFormatDto;
import com.daquv.quvi.dto.tool.ToolDefinition;
import com.daquv.quvi.entity.NodeType;
import lombok.Builder;
import lombok.Value;

import java.util.List;
import java.util.Objects;

@Value
@Builder(toBuilder = true)
public class AgentStepConfig {
    NodeType nodeType;
    String nodeAlias;
    String promptContent;
    String systemPromptContent;
    /** node 에 배선된 system prompt 의 description. 배선이 없으면 null. */
    String systemPromptDescription;
    List<ToolDefinition> toolDefinitions;
    ResponseFormatDto responseFormat;
    NodeOverride nodeOverride;

    /**
     * {@code nodeType} 에 매핑된 step 의 도구 정의. 그 step 이 없거나 도구가 비면 빈 리스트 —
     * 다른 step 의 도구로 대신하지 않는다.
     */
    public static List<ToolDefinition> linkedToolDefinitions(
            List<AgentStepConfig> steps, NodeType nodeType) {
        if (steps == null) return List.of();
        return steps.stream()
                .filter(s -> s.getNodeType() == nodeType)
                .findFirst()
                .map(AgentStepConfig::getToolDefinitions)
                .filter(Objects::nonNull)
                .orElse(List.of());
    }
}
