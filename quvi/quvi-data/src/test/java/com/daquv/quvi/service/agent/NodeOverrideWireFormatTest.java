package com.daquv.quvi.service.agent;

import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — LLM 항목이 별도 타입으로 갈려도 저장된 override 는 평면 JSON 한 벌
 * 그대로 읽히고(걷어낸 칸이 남아 있어도), agent 제어값만 담긴 override 는 LLM 병합 결과를 건드리지 않는다.
 * 항목이 없는 묶음은 읽어도 써도 "override 없음" 이다 — 편집기와 실행이 같은 칸을 달리 읽지 않는다.
 */
class NodeOverrideWireFormatTest {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    /** 이미 저장돼 있는 형태 — LLM 항목과 agent 제어값이 한 겹에 섞여 있다. */
    private static final String STORED_FLAT_JSON = """
            {"modelName":"gemini-2.5-pro","modelType":"gemini",\
            "url":"https://generativelanguage.googleapis.com/v1beta",\
            "temperature":0.3,"maxTokens":8192,"thinkingBudget":1024,\
            "verbosity":"low","effort":"medium","parallelToolCalls":true,\
            "firstToolChoice":"auto","autoCodeMapping":false,"maxIterations":4,"retryCount":2}""";

    @Test
    void storedFlatJson_readsIntoBothGroups() {
        NodeOverride ov = NodeOverrideJson.parse(STORED_FLAT_JSON);

        assertThat(ov.getModelName()).isEqualTo("gemini-2.5-pro");
        assertThat(ov.getMaxIterations()).isEqualTo(4);
        assertThat(ov.getRetryCount()).isEqualTo(2);
    }

    @Test
    void writeThenRead_staysFlat() throws Exception {
        NodeOverride ov = NodeOverrideJson.parse(STORED_FLAT_JSON);

        String written = NodeOverrideJson.serialize(ov);

        assertThat(MAPPER.readTree(written).get("modelName").asText()).isEqualTo("gemini-2.5-pro");
        assertThat(MAPPER.readTree(written).get("maxIterations").asInt()).isEqualTo(4);
        assertThat(MAPPER.readTree(written).has("firstToolChoice")).as("걷어낸 칸은 읽어도 다시 쓰지 않는다").isFalse();
        assertThat(MAPPER.readTree(written).has("autoCodeMapping")).as("걷어낸 칸은 읽어도 다시 쓰지 않는다").isFalse();
    }

    /** 이름을 바꾸기 전에 저장된 Suggestion 의 override — 읽으면 새 칸에 서고, 다시 쓰면 새 이름 하나만 남는다. */
    @Test
    void legacyMaxSqlErrorRetries_readsAsMaxRepeatedFailures_andIsNotWrittenBack() throws Exception {
        NodeOverride ov = NodeOverrideJson.parse("{\"maxIterations\":10,\"maxSqlErrorRetries\":5}");

        String written = NodeOverrideJson.serialize(ov);

        assertThat(ov.getMaxRepeatedFailures()).isEqualTo(5);
        assertThat(MAPPER.readTree(written).get("maxRepeatedFailures").asInt()).isEqualTo(5);
        assertThat(MAPPER.readTree(written).has("maxSqlErrorRetries")).isFalse();
    }

    @Test
    void emptyOrUnreadableOverride_readsAndWritesAsAbsent() {
        assertThat(NodeOverrideJson.parse("{}")).isNull();
        assertThat(NodeOverrideJson.parse("{\"firstToolChoice\":\"auto\"}")).as("걷어낸 칸만 남은 행").isNull();
        assertThat(NodeOverrideJson.parse("not json")).isNull();
        assertThat(NodeOverrideJson.parse(NodeConfig.builder()
                .universeId(1L).versionId(7L).nodeOverride("not json").build())).as("행째 읽어도 깨진 칸은 없음").isNull();
        assertThat(NodeOverrideJson.serialize(new NodeOverride())).isNull();
    }
}
