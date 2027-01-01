package com.daquv.quvi.entity;

/**
 * MCP Server 연결의 인증 모드. 2점 모델 — shared-secret 중간 티어는 없다
 * (무인증 | OAuth 2.1).
 *
 * <ul>
 *   <li>{@link #NONE} — 무인증. open/read-only/저위험 도구. {@code Authorization} 헤더를 붙이지 않는다.</li>
 *   <li>{@link #OAUTH} — OAuth 2.1 per-user 토큰. 보호된(특히 write) 도구의 유일한 인증 경로.
 *       표준 MCP OAuth client(401→PRM/AS discovery · authorization-code+PKCE · resource indicator ·
 *       refresh · 1회 consent)로 *질문한 사용자로서* 호출한다. 토큰이 없으면 호출이 실패하는 게 아니라
 *       {@code McpConsentRequiredException} 으로 동의 흐름을 유도한다
 *       ({@code DefaultMcpCredentialProvider}).</li>
 * </ul>
 */
public enum McpAuthMode {
    NONE,
    OAUTH
}
