package com.daquv.quvi.entity;

import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — agent 루프의 상한은 node 종류마다 따로 선언되고, 성격이 다른 루프는 한 값을
 * 나눠 쓰지 않는다. 상한이 하나뿐이던 때는 긴 루프를 살리려고 특정 node 에만 하한을 덧대야 했다.
 */
class AgentLoopCeilingTest {

    /** agent 루프를 도는 node. */
    private static final Set<NodeType> LOOPING = EnumSet.of(
            NodeType.SQL_AGENT,
            NodeType.ORCHESTRATOR,
            NodeType.QUVI_BOT,
            NodeType.PROSPECTOR);

    @Test
    void everyLoopingNode_declaresItsOwnCeiling() {
        assertThat(LOOPING)
                .allSatisfy(nt -> assertThat(nt.getDefaultMaxIterations()).isPositive());
    }

    @Test
    void nonLoopingNodes_declareNoCeiling() {
        assertThat(EnumSet.complementOf(EnumSet.copyOf(LOOPING)))
                .allSatisfy(nt -> assertThat(nt.getDefaultMaxIterations()).isZero());
    }

    /** 한 값이 모든 루프를 지배하지 않는다 — 그게 하한을 덧대게 만든 원인이었다. */
    @Test
    void loopingNodes_doNotAllShareOneCeiling() {
        Set<Integer> ceilings = LOOPING.stream()
                .map(NodeType::getDefaultMaxIterations)
                .collect(Collectors.toSet());

        assertThat(ceilings).hasSizeGreaterThan(1);
    }

}
