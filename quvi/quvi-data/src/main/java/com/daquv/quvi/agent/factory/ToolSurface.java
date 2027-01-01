package com.daquv.quvi.agent.factory;

import com.daquv.quvi.agent.common.AgentDomainState;
import com.daquv.quvi.agent.common.tool.ToolDispatcher;
import com.daquv.quvi.dto.tool.ToolDefinition;

import java.util.List;

/**
 * BOT tool 표면 — 정의(tools/list 용)와 dispatch multiplexer(tools/call 용)를 함께 담는다.
 *
 * <p>MCP 정방향 서버가 LLM node 없이 agent tool 만 소비할 때 쓰는 조립 결과(각 agent 팩토리의
 * {@code build*ToolSurface}). "driver 만 갈아끼운다" — 같은 tool 소스를 외부 frontier agent 의
 * JSON-RPC 가 직접 부른다.
 */
public record ToolSurface<S extends AgentDomainState>(
        List<ToolDefinition> definitions,
        ToolDispatcher<S> handler) {
}
