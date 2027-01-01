package com.daquv.quvi.service.mcp;

import java.util.Map;

/**
 * MCP {@code tools/list} 가 반환한 단일 도구 스펙 (transport 중립).
 *
 * @param name        원격 서버 기준 도구 이름 (namespacing 전 raw name)
 * @param inputSchema JSON Schema (LLM {@code tools} field 의 parameters 로 그대로 전달)
 */
public record McpToolSpec(String name, String description, Map<String, Object> inputSchema) {
}
