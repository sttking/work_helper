package com.daquv.quvi.service.agent;

import com.daquv.quvi.entity.NodeType;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 루프를 도는 node 의 기본 시드는 루프 상한을 설정 값으로 심는다. 상한이 코드
 * 속 fallback 으로만 살면 운영자가 설정 어디서도 그 수를 볼 수 없다.
 *
 * Rule: PL-I10
 */
class DefaultNodeConfigSeederOverrideTest {

    @Test
    void loopingNode_seedsItsCeilingAsAnOverrideValue() {
        for (NodeType nt : NodeType.values()) {
            String json = DefaultNodeConfigSeeder.defaultOverrideJson(nt);
            if (nt.getDefaultMaxIterations() <= 0) {
                assertThat(json).as(nt.name()).isNull();
                continue;
            }
            NodeOverride ov = NodeOverrideJson.parse(json);
            assertThat(ov).as(nt.name()).isNotNull();
            assertThat(ov.getMaxIterations()).as(nt.name()).isEqualTo(nt.getDefaultMaxIterations());
            // 상한 말고는 아무것도 안 심는다 — LLM 쪽 override 가 생기면 "override 있음" 으로 읽힌다.
            assertThat(ov.hasAnyOverride()).as(nt.name()).isFalse();
            assertThat(ov.getRetryCount()).as(nt.name()).isNull();
            assertThat(ov.getMaxRepeatedFailures()).as(nt.name()).isNull();
        }
    }
}
