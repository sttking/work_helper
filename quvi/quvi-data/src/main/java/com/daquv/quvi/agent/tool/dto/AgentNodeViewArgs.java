package com.daquv.quvi.agent.tool.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** ListContexts area agentNodes view 의 filters — 잘린 본문을 이어 읽는 offset 은 ListContexts 의 것이다. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AgentNodeViewArgs(String nodeType, String systemPromptDescription, String userPromptDescription,
                                String toolNames, String residentTools, Boolean residentToolsDefault, String name) {
}
