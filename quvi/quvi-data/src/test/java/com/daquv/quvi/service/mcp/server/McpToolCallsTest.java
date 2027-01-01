package com.daquv.quvi.service.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * Purpose: invariant — tool 실행 중 잡히지 않은 예외도 JSON-RPC 오류나 HTTP 오류가 아니라 {@code result.isError} 인 tool
 *          결과로 끝난다. 호출자가 고칠 수 있는 인자 거절은 그 문장이, 그 밖은 내부 원문(DB 주소 등) 대신 일반 문장이 실린다.
 *
 * Rule: MSF-T3
 */
class McpToolCallsTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static String text(JsonNode result) {
        return result.path("content").path(0).path("text").asText();
    }

    @Test
    void aResultIsReturnedAsItIs() {
        JsonNode ok = McpToolSupport.toolResult(MAPPER, "rows", false);

        assertThat(McpToolCalls.contained(MAPPER, "GetAnswer", "u", () -> ok)).isSameAs(ok);
    }

    @Test
    void anUncaughtFailureBecomesAToolError_withoutTheInternalMessage() {
        JsonNode result = McpToolCalls.contained(MAPPER, "GetAnswer", "u", () -> {
            throw new IllegalStateException("Connection refused: jdbc:postgresql://10.0.0.5:5432/quvi");
        });

        assertThat(result.path("isError").asBoolean()).isTrue();
        assertThat(text(result)).isNotBlank().doesNotContain("jdbc:", "10.0.0.5");
    }

    @Test
    void aRefusedArgumentKeepsItsSentence() {
        JsonNode result = McpToolCalls.contained(MAPPER, "GetAnswer", "u", () -> {
            throw new IllegalArgumentException("'workflowId' is required");
        });

        assertThat(result.path("isError").asBoolean()).isTrue();
        assertThat(text(result)).isEqualTo("'workflowId' is required");
    }

    @Test
    void theFenceHandsTheErrorSentenceToTheCallerThatRecordsTheLine() {
        List<String> escaped = new ArrayList<>();

        JsonNode result = McpToolCalls.contained(MAPPER, "GetAnswer", "u", () -> {
            throw new IllegalArgumentException("'workflowId' is required");
        }, escaped::add);

        assertThat(escaped).containsExactly("'workflowId' is required");
        assertThat(text(result)).isEqualTo("'workflowId' is required");
    }
}
