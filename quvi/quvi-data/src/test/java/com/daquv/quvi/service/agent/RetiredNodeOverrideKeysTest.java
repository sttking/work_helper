package com.daquv.quvi.service.agent;

import com.daquv.quvi.entity.NodeType;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 배포된 node override 에 남은 걷어낸 deepThink 칸은 읽을 때 무시되고, 그 node 의 다른 조정은 그대로 읽힌다.
 * 어느 node 의 편집 화면에도 그 칸은 서지 않는다.
 */
class RetiredNodeOverrideKeysTest {

    @Test
    void aStoredDeepThinkKeyIsIgnoredAndTheRestOfTheOverrideIsRead() {
        NodeOverride read = NodeOverrideJson.parse("{\"deepThink\":true,\"maxIterations\":7}");

        assertThat(read).isNotNull();
        assertThat(read.getMaxIterations()).isEqualTo(7);
    }

    @Test
    void anOverrideThatHoldsOnlyTheRetiredKeyReadsAsNoOverride() {
        assertThat(NodeOverrideJson.parse("{\"deepThink\":true}")).isNull();
    }

    @Test
    void deepThinkIsShownOnNoNode() {
        for (NodeType node : NodeType.values()) {
            assertThat(NodeOverrideChoices.switchDefaults(node)).as(node.name()).doesNotContainKey("deepThink");
        }
    }
}
