package com.daquv.quvi.service.workflow;

import java.util.Set;

import com.daquv.quvi.entity.NodeType;

/**
 * turn 이 답한 뒤 그 turn 을 읽는 호출이 그 turn 의 Workflow 에 붙이는 Node 의 이름. 이 Node 는 turn 의 단계가 아니다 — turn 의
 * 소요·토큰·active 판정에서 빠지고, 화면은 종료 선 아래에 따로 그린다.
 *
 * <p>함정: 시작 시각으로 가를 수 없다. 이 호출은 turn 이 끝나기 직전에 시작해 turn 보다 먼저 끝나기도 하므로 이름이 기준이다.
 */
public final class AfterTurnNodes {

    private static final Set<String> NAMES = Set.of(NodeType.LABEL_REVIEW.getNodeName(),
            NodeType.ANALYSIS_INTENT.getNodeName(), NodeType.STARTER_HARVEST.getNodeName());

    private AfterTurnNodes() {}

    public static boolean is(String nodeName) {
        return nodeName != null && NAMES.contains(nodeName);
    }
}
