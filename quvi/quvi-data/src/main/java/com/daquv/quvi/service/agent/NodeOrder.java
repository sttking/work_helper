package com.daquv.quvi.service.agent;

import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * AgentType 별 node 실행 순서 (표시 전용 미러).
 *
 * <p>실행 토폴로지의 정본은 각 실행기 코드다 — 순서·분기·조건부 skip 은 데이터가 아니라 코드
 * 소관이다. 여기 목록은 그 코드를 읽어 옮긴 것이고, 목록에 없는 node 는 enum 선언 순서로 뒤에
 * 붙는다 (새 node 가 추가돼도 화면은 안 깨지고 순서만 뒤로 밀린다 — 조용한 누락 대신 눈에 띄는
 * 위치 이상으로 드러나게).
 *
 * <p>출처: NL2SQL = {@code ExecuteAgent#semanticQueryWorkflow}, BOT = {@code ExecuteToolLoop}
 * (끝의 PROSPECTOR 는 agent 의 turn 이 아니라 끝난 turn 을 따로 읽는다). UTILITY 는 서로 이어지는 체인이 아니라 각각 별도
 * 진입점이라 순서를 두지 않는다.
 *
 * <p>채널 밖(코어)에 있는 이유는 이 순서를 콘솔과 화면이 함께 말해야 하기 때문이다.
 */
public final class NodeOrder {

    static final Map<AgentType, List<NodeType>> NODE_ORDER = Map.of(
            AgentType.NL2SQL, List.of(
                    NodeType.SCHEMA_LINKING,
                    NodeType.EXPRESSION_LINKING,
                    NodeType.SQL_AGENT,
                    NodeType.LABEL),
            AgentType.BOT, List.of(
                    NodeType.QUVI_BOT,
                    NodeType.PROSPECTOR));

    /** 흐름상 위치가 일렬이 아닌 node 의 한 줄 주석 (분기 / 병렬 / 비동기 side-channel). */
    public static final Map<NodeType, String> FLOW_NOTE = Map.of(
            NodeType.CONTEXT_COMPACT, "side-channel at the context threshold",
            NodeType.EXPRESSION_LINKING, "inside the SQL agent, where it receives Expressions",
            NodeType.PROSPECTOR, "off the agent's turn, reads finished turns and leaves Suggestions");

    private NodeOrder() {}

    /** 실행 순서대로 정렬된 node 목록. 순서 미정의 node 는 enum 순서로 뒤에 붙는다. */
    public static List<NodeType> nodesInOrder(AgentType pt) {
        List<NodeType> ordered = new ArrayList<>();
        for (NodeType nt : NODE_ORDER.getOrDefault(pt, List.of())) {
            if (nt.allowedIn(pt)) ordered.add(nt);
        }
        for (NodeType nt : NodeType.values()) {
            if (nt.allowedIn(pt) && !ordered.contains(nt)) ordered.add(nt);
        }
        return ordered;
    }
}
