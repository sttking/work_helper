package com.daquv.quvi.dto.context;

import com.daquv.quvi.entity.AgentType;

import java.util.Set;

/** @param agentTypes 빈 집합 = universal. {@code null} 은 거부된다 — 빠뜨린 칸을 universal 로 읽지 않는다 */
public record AgentTypesRequest(Set<AgentType> agentTypes) {}
