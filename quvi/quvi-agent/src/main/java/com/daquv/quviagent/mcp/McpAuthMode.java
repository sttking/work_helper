package com.daquv.quviagent.mcp;

import java.util.Locale;

import com.daquv.quviagent.storedvalue.StoredEnum;

/**
 * quring 이 등록된 MCP Server 에 붙을 때 쓰는 인증 방식.
 *
 * <ul>
 *   <li>{@link #OAUTH}: 기본값 — quring 발급 토큰({@code quringIssued=true}) 또는 외부 OAuth 2.1 (CIMD/DCR 또는 사전 등록
 *       {@code client_id}/{@code client_secret}/{@code scope})</li>
 *   <li>{@link #SHARED_HEADER}: 공용 API Key / 고정 헤더 (관리자가 등록 시 설정, 모든 호출에 동일 헤더 전송)</li>
 *   <li>{@link #PERSONAL_KEY}: 개인별 API Key (사용자마다 본인 키를 등록해 호출 시 주입)</li>
 *   <li>{@link #SERVICE_TOKEN}: 무인(비사람) 서비스 토큰 (OAuth 2.0 {@code client_credentials})</li>
 *   <li>{@link #NONE}: 무인증 내부망 HTTP MCP (인증 헤더 없이 호출)</li>
 * </ul>
 */
@StoredEnum
public enum McpAuthMode {
    OAUTH,
    SHARED_HEADER,
    PERSONAL_KEY,
    SERVICE_TOKEN,
    NONE,
    /** 더 새 버전이 저장한, 이 버전이 모르는 방식 — 그 서버에는 붙지 않는다. */
    UNREAD;

    /** 부르는 사람 자신의 것(grant·quring 이 찍은 토큰·개인 키)으로 부르는가 — 아니면 서버는 누가 부르는지 알 수 없다. */
    public boolean callsAsPerson() {
        return this == OAUTH || this == PERSONAL_KEY;
    }

    public static McpAuthMode parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return OAUTH;
        }
        try {
            McpAuthMode named = McpAuthMode.valueOf(raw.strip().toUpperCase(Locale.ROOT));
            if (named != UNREAD) {
                return named;
            }
        } catch (IllegalArgumentException e) {
            // 아래에서 거절한다
        }
        throw new IllegalArgumentException("Unknown MCP authMode: " + raw);
    }
}
