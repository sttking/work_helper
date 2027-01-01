package com.daquv.quvi.service.suggestion;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — <b>인자 이름을 {@code agentTypes} 로 바꾸기 전에 {@code pipelineTypes} 로 저장된 AddContext Suggestion 은
 * 지금 이름으로 남긴 것과 같은 정체를 받는다.</b> 옛 이름을 놓치면 실릴 agent 가 기본값(NL2SQL)으로 읽혀, BOT 용 Skill 이 Semantic
 * Context Skill 로 잡히고 Semantic Layer 이름까지 쥔다.
 */
class AStoredSuggestionUnderTheFormerArgNameKeepsItsIdentityTest {

    @Test
    void aBotSkillStoredAsPipelineTypesIsNotTakenForASemanticContextSkill() {
        Map<String, Object> stored = Map.of("type", "skill", "name", "월말 마감",
                "pipelineTypes", List.of("BOT"), "nodes", List.of("sqlAgent", "quviBot"));
        Map<String, Object> current = Map.of("type", "skill", "name", "월말 마감",
                "agentTypes", List.of("BOT"), "nodes", List.of("sqlAgent", "quviBot"));

        assertThat(NewItemIdentity.keysOf("AddContext", stored))
                .isEqualTo(NewItemIdentity.keysOf("AddContext", current))
                .hasSize(1);
    }

    @Test
    void anNl2sqlSkillStoredAsPipelineTypesStillHoldsItsSemanticLayerName() {
        Map<String, Object> stored = Map.of("type", "skill", "name", "월말 마감",
                "pipelineTypes", List.of("NL2SQL"), "nodes", List.of("sqlAgent"));

        assertThat(NewItemIdentity.keysOf("AddContext", stored))
                .isEqualTo(NewItemIdentity.keysOf("AddContext", Map.of("type", "skill", "name", "월말 마감",
                        "agentTypes", List.of("NL2SQL"), "nodes", List.of("sqlAgent"))))
                .hasSize(2);
    }
}
