package com.daquv.quvi.agent.common.tool;

import java.util.Map;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 실행된 호출과 막힌 시도의 기록은 같은 조립점에서 나오고, 모델이 지어낸 tool 이름이
 *          {@code "} 나 {@code \} 를 품어도 읽을 수 있는 JSON 이다.
 */
class ToolCallJsonTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void recordsToolAndArguments() throws Exception {
        JsonNode call = MAPPER.readTree(ToolCallJson.of("SearchWeb", Map.of("query", "q")));

        assertThat(call.path("tool").asText()).isEqualTo("SearchWeb");
        assertThat(call.path("arguments").path("query").asText()).isEqualTo("q");
    }

    @Test
    void awkwardToolNameStaysReadableJson() throws Exception {
        String name = "a\"b\\c";

        JsonNode call = MAPPER.readTree(ToolCallJson.of(name, Map.of()));

        assertThat(call.path("tool").asText()).isEqualTo(name);
    }
}
