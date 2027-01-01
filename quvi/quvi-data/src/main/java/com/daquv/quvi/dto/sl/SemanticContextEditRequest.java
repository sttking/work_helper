package com.daquv.quvi.dto.sl;

import java.util.Set;

import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;

/**
 * @param title         {@code null} 이면 이름을 그대로 둔다
 * @param body          {@code null} 이면 이름·본문·적용 조건을 그대로 둔다
 * @param agentTypes {@code null} 이면 그대로. 빈 배열은 거부된다
 * @param nodes         {@code null} 이면 그대로. 빈 배열은 거부되고, sqlAgent 를 빼는 값도 거부된다
 */
public record SemanticContextEditRequest(String title, String description, String body,
                                         Set<AgentType> agentTypes, Set<NodeType> nodes) {}
