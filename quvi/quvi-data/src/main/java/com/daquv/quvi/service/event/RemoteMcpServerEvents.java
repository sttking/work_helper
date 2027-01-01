package com.daquv.quvi.service.event;

/**
 * MCP Server 연결 설정 변경 이벤트. {@code RemoteMcpServerService} 가 publish,
 * {@code McpConnectionManager} 가 listen 해 워커 집합을 다시 맞춘다.
 *
 * <p>서비스가 관리자를 직접 부르지 않고 이벤트를 쓰는 이유는 <b>커밋 경계</b> 다 — CRUD 는
 * {@code @Transactional} 안에서 돌고, 그 안에서 연결 스레드를 갈아끼우면 롤백된 설정으로 붙는다.
 */
public final class RemoteMcpServerEvents {

    private RemoteMcpServerEvents() {}

    /**
     * MCP Server가 생기거나 바뀌거나 지워졌음 — 어느 서버인지는 싣지 않는다. 관리자가 어차피 enabled
     * 목록 전체를 다시 읽어 대조하므로(설정 지문 비교) 대상을 좁혀봐야 쓰는 데가 없다.
     *
     * @param reason 로그 전용 (예: {@code "create"}, {@code "update"})
     */
    public record ConnectionConfigChanged(String reason) {}
}
