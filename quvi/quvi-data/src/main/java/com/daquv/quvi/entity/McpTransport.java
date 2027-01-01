package com.daquv.quvi.entity;

/**
 * MCP Server 연결의 transport.
 *
 * <p>MVP 는 {@link #HTTP}(streamable-HTTP JSON-RPC) 만 지원한다. {@link #STDIO}
 * (air-gap 로컬 프로세스) 는 스키마 forward-compat 용으로만 정의돼 있고 클라이언트
 * 구현은 추후 — 현재 STDIO 서버는 discovery/call 시 명시적 에러로 surface 한다.
 *
 * <p>{@link #WEBHOOK} 은 MCP Server 가 아니라 같은 목록·같은 승인 흐름에 서는 Webhook 의 표식이다 — 새 column 대신
 * 이 칸이 종류를 가른다. 발견·연결은 이 행을 보지 않는다(보면 tools/list 대신 그 URL 로 POST 가 나간다).
 */
public enum McpTransport {
    HTTP,
    STDIO,
    WEBHOOK
}
