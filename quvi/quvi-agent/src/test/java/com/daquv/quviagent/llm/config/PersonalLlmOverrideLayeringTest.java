package com.daquv.quviagent.llm.config;


import com.daquv.quviagent.llm.config.LlmOverride;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 운영자가 node 에 따로 정한 항목은 그 node 에서 사람의 언어모델 조정보다 앞서고, node 가 안 정한
 * 항목만 사람을 따른다(둘 다 범위 값 위에 선다). 모델은 공급자·주소·이름이 한 묶음이라 node 가 하나라도 정했으면 사람의 모델은
 * 그 node 에 섞이지 않는다.
 *
 * Rule: LLM-I6, UNI-C7
 */
class PersonalLlmOverrideLayeringTest {

    private static LlmConfig base(LlmOverride personal) {
        return LlmConfig.builder()
                .url("http://range").modelName("범위-모델").modelType("vllm")
                .temperature(0.1).maxTokens(4096)
                .personalOverride(personal)
                .build();
    }

    private static LlmOverride node(String modelName, Double temperature) {
        LlmOverride n = new LlmOverride();
        n.setModelName(modelName);
        n.setTemperature(temperature);
        return n;
    }

    private static LlmOverride personal(String modelName) {
        LlmOverride p = new LlmOverride();
        p.setModelName(modelName);
        return p;
    }

    private static LlmOverride personal(String modelType, String url, String modelName, String effort) {
        LlmOverride p = new LlmOverride();
        p.setModelType(modelType);
        p.setUrl(url);
        p.setModelName(modelName);
        p.setEffort(effort);
        return p;
    }

    @Test
    void theNodeBeatsThePerson() {
        LlmConfig merged = NodeLlmConfigFactory.mergeConfig(
                base(personal("개인-모델")), node("node-모델", 0.7));

        assertThat(merged.getModelName()).isEqualTo("node-모델");
    }

    /** node 가 안 정한 항목은 사람을 따른다 — 라우팅에 모델만 정해 두었으면 생각 수준은 사람이 고른 값이다. */
    @Test
    void itemsTheNodeDidNotSet_followThePerson() {
        LlmOverride lowEffort = new LlmOverride();
        lowEffort.setEffort("low");
        LlmConfig merged = NodeLlmConfigFactory.mergeConfig(
                base(personal("gemini", "https://g", "개인-모델", "high")), lowEffort);

        assertThat(merged.getEffortLevel()).isEqualTo("low");
        assertThat(merged.getModelName()).isEqualTo("개인-모델");
        assertThat(merged.getUrlSpec()).isEqualTo("https://g");
    }

    /** node 가 모델 이름만 정해도 사람이 고른 공급자·주소는 그 node 에 섞이지 않는다 — 섞이면 엉뚱한 endpoint 로 나간다. */
    @Test
    void aNodeModel_takesNoneOfThePersonsModelFields() {
        LlmConfig merged = NodeLlmConfigFactory.mergeConfig(
                base(personal("gemini", "https://g", "개인-모델", "high")), node("node-모델", null));

        assertThat(merged.getModelName()).isEqualTo("node-모델");
        assertThat(merged.getModelType()).isEqualTo("vllm");
        assertThat(merged.getUrlSpec()).isEqualTo("http://range");
        assertThat(merged.getEffortLevel()).isEqualTo("high");
    }

    /** node 조정이 없어도 사람 조정은 범위 값 위에 얹힌다. */
    @Test
    void personalAppliesWithoutAnyNodeOverride() {
        LlmConfig merged = NodeLlmConfigFactory.mergeConfig(base(personal("개인-모델")), null);

        assertThat(merged.getModelName()).isEqualTo("개인-모델");
        assertThat(merged.getUrl()).isEqualTo("http://range");
    }

    @Test
    void withoutAPersonalOverride_nothingChanges() {
        LlmConfig merged = NodeLlmConfigFactory.mergeConfig(base(null), node("node-모델", null));

        assertThat(merged.getModelName()).isEqualTo("node-모델");
    }

    /** 표시용 모델명도 같은 순서로 푼다 — 실제 호출과 화면이 다른 모델을 가리키면 안 된다. */
    @Test
    void theDisplayedModelNameFollowsTheSameOrder() {
        assertThat(NodeLlmConfigFactory.resolveModelName(base(personal("개인-모델")), node("node-모델", null)))
                .isEqualTo("node-모델");
        assertThat(NodeLlmConfigFactory.resolveModelName(base(personal("개인-모델")), node(null, 0.7)))
                .isEqualTo("개인-모델");
    }

    /** 개인 조정은 결과에도 실려 다닌다 — 한 번 더 병합해도 답이 흔들리지 않는다. */
    @Test
    void mergingTwice_yieldsTheSameAnswer() {
        LlmConfig once = NodeLlmConfigFactory.mergeConfig(base(personal("개인-모델")), node("node-모델", 0.7));
        LlmConfig twice = NodeLlmConfigFactory.mergeConfig(once, node("node-모델", 0.7));

        assertThat(twice.getModelName()).isEqualTo("node-모델");
        assertThat(twice.getTemperature()).isEqualTo(0.7);
    }
}
