package com.daquv.quvi.service.agent;

import com.daquv.quvi.entity.AgentType;

import java.util.List;

/**
 * 한 AgentType 에 속한 node 들. node 를 Agent 별로 묶어 내보내는 이유는 한 목록에 쏟으면
 * 어느 node 가 어느 Agent의 것인지가 사라지기 때문이다 — 그 상태에서는 채팅 경로에 없는
 * node 가 채팅 경로의 node 들 사이에 섞여 보인다.
 *
 * @param nodes 실행 순서({@link NodeOrder}) 대로. 순서가 정의되지 않은 Agent은
 *              enum 선언 순서다 — 그 계열은 이어지는 체인이 아니라 각각 별도 진입점이다
 */
public record NodeAgentGroup(
        AgentType agentType,
        String description,
        List<NodeRowView> nodes) {}
