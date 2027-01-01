package com.daquv.quvi.service.mcp;

import com.daquv.quvi.dto.tool.ToolDefinition;
import com.daquv.quvi.entity.RemoteMcpServer;

/**
 * Registry 의 단일 엔트리. namespaced 도구 이름 1개를 그 출처 서버 + 원격 raw 이름 +
 * LLM 노출용 {@link ToolDefinition} 과 묶는다.
 *
 * @param server      이 도구를 제공하는 MCP Server
 * @param rawName     서버 기준 raw 도구 이름 (namespacing prefix 제거 후 — tools/call 에 사용)
 * @param definition  LLM {@code tools} field 노출용 정의 (name 은 namespaced)
 */
public record McpToolEntry(RemoteMcpServer server, String rawName, ToolDefinition definition) {
}
