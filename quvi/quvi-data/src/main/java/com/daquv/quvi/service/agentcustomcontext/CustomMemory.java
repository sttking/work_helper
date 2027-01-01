package com.daquv.quvi.service.agentcustomcontext;

import java.util.Set;

import com.daquv.quvi.entity.NodeType;

/**
 * 이 실행에 실릴 custom memory 한 건 — 본문과 실릴 자리. 블록으로 굳히는 것은 node 마다 프롬프트 빌더가 한다.
 *
 * @param nodes 실릴 node. {@code null} 이면 자리를 정하지 않은 것이라 모든 node 에 실린다(실행 state 를 직접 꾸리는 자리).
 *              빈 집합이면 어디에도 실리지 않는다 — 등록된 항목은 언제나 고른 node 를 싣는다
 */
public record CustomMemory(String title, String body, Set<NodeType> nodes) {

    /** 이 node 에 실리는가 — node 가 {@code null} 이면(대응 node 없는 prompt) 실린다. */
    public boolean appliesTo(NodeType node) {
        return CustomContextNodes.loadsAt(nodes, node);
    }
}
