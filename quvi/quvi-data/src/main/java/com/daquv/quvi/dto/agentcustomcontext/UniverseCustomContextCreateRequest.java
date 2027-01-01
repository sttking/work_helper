package com.daquv.quvi.dto.agentcustomcontext;

import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;

import java.util.Set;

/**
 * 운영자가 universe 소유 custom context 를 새로 쓸 때의 입력.
 *
 * @param agentTypes 실릴 agent. {@code null} 이면 기본값({@code NL2SQL}), 빈 집합은 거부된다
 * @param nodes 그 agent 안에서 실릴 node — 하나 이상. 비면 거부된다
 */
public record UniverseCustomContextCreateRequest(AgentCustomContextKind kind, String title, String description,
                                                 String body, Integer priority, Set<AgentType> agentTypes,
                                                 Set<NodeType> nodes) {}
