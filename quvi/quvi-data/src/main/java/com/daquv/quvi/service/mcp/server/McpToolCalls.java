package com.daquv.quvi.service.mcp.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;

import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * {@code tools/call} 의 마지막 울타리 — tool 이 잡지 못한 예외도 {@code result.isError} 로 끝난다.
 *
 * <p>새면 GlobalExceptionHandler 가 JSON-RPC 가 아닌 HTTP 500(·400)으로 답해 client 는 사유를 읽지 못한다. tool 마다 자기
 * 실패를 잡는 것과 별개로, 표면의 {@code tools/call} 은 모두 이것을 거친다.
 */
@Slf4j
public final class McpToolCalls {

    private McpToolCalls() {}

    public static JsonNode contained(ObjectMapper mapper, String tool, String userId, Supplier<JsonNode> call) {
        return contained(mapper, tool, userId, call, error -> { });
    }

    /** @param onEscape 울타리에 닿은 예외의 결과 문장을 받는다 — 그 호출이 남길 줄이 있으면 여기서 남긴다 */
    public static JsonNode contained(ObjectMapper mapper, String tool, String userId, Supplier<JsonNode> call,
                                     Consumer<String> onEscape) {
        try {
            return call.get();
        } catch (RuntimeException e) {
            log.warn("MCP tools/call 이 잡지 못한 예외 (tool={}, userId={})", tool, userId, e);
            String error = McpToolSupport.errorText(e);
            onEscape.accept(error);
            return McpToolSupport.toolResult(mapper, error, true);
        }
    }
}
