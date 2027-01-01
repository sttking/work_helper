package com.daquv.quvi.dto.agentcustomcontext;

import java.util.Set;

import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;

/**
 * 운영자가 universe 소유 custom context 의 실릴 자리를 바꿀 때의 입력.
 *
 * @param agentTypes {@code null} 이면 그대로. 빈 집합은 거부된다
 * @param nodes {@code null} 이면 그대로. 빈 집합은 거부된다
 */
public record UniverseCustomContextScopeRequest(Set<AgentType> agentTypes, Set<NodeType> nodes) {}
