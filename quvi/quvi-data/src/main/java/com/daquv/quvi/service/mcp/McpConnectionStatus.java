package com.daquv.quvi.service.mcp;

/**
 * MCP Server 1개의 연결 상태 — {@link McpConnectionManager} 가 갱신하고 {@code /mcp} 화면이 읽는다.
 *
 * <p>연결 테스트(지금 붙어 보는 것)와 레지스트리(지금 등록된 것)는 서로를 반증하지 못한다 — 둘 다
 * <b>마지막으로 언제 무엇을 발견했는지</b>를 모른다. 그 질문의 답이 여기 있다.
 *
 * @param toolCount         마지막 성공한 발견이 등록한 도구 수
 * @param lastDiscoveryAtMs 마지막 발견 성공 시각(epoch ms). 한 번도 성공한 적 없으면 null
 * @param lastError         마지막 실패 메시지. 현재 정상이면 null
 */
public record McpConnectionStatus(Long serverId, String alias, State state, int toolCount,
                                  Long lastDiscoveryAtMs, String lastError) {

    public enum State {
        /** 첫 연결 시도 중 — 아직 성공도 실패도 아니다. */
        CONNECTING,
        /** 발견 성공 + 서버→클라이언트 수신 스트림이 살아 있음. */
        CONNECTED,
        /** 발견은 성공했지만 서버가 수신 채널을 제공하지 않음 — 주기 폴링으로 최신화한다. */
        POLLING,
        /** 연결/발견 실패. backoff 로 재시도 중이며, 직전 도구 슬라이스는 유지된다. */
        DISCONNECTED
    }

    public static McpConnectionStatus connecting(Long serverId, String alias) {
        return new McpConnectionStatus(serverId, alias, State.CONNECTING, 0, null, null);
    }

    public McpConnectionStatus discovered(State newState, int tools, long atMs) {
        return new McpConnectionStatus(serverId, alias, newState, tools, atMs, null);
    }

    public McpConnectionStatus failed(String error) {
        return new McpConnectionStatus(serverId, alias, State.DISCONNECTED, toolCount,
                lastDiscoveryAtMs, error);
    }
}
