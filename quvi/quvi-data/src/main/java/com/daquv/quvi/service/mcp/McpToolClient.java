package com.daquv.quvi.service.mcp;

import com.daquv.quvi.entity.RemoteMcpServer;

import java.util.List;
import java.util.Map;

/**
 * 외부 MCP Server의 도구를 소비(consume)하기 위한 SDK-agnostic 추상화.
 *
 * <p>quvi-data 를 MCP wire 디테일에 결합시키지 않기 위한 절연 경계. 현재 구현은
 * {@code HttpMcpToolClient}(streamable-HTTP JSON-RPC) 하나지만, 공식 MCP Java SDK /
 * Spring AI MCP / stdio transport 로 교체해도 이 인터페이스만 만족하면 상위(registry·
 * handler·discovery)는 그대로 돈다.
 */
public interface McpToolClient {

    /**
     * {@code tools/list} — 서버가 노출하는 도구 스펙 목록.
     *
     * @throws McpClientException 연결/프로토콜 실패 시
     */
    List<McpToolSpec> listTools(RemoteMcpServer server);

    /**
     * {@code tools/call} — 도구 1개를 실행하고 결과 텍스트를 반환.
     *
     * @param toolName  서버 기준 raw 도구 이름 (namespacing prefix 제거 후)
     * @param userId    질문한 사용자(quvi_user PK). 인증 모드가 OAUTH 면 per-user 토큰 선택에 쓰인다
     *                  (Phase 2). NONE 이면 무시된다.
     * @return 도구 결과 텍스트 (MCP content 블록을 합친 것). tool-result 로 LLM 에 그대로 전달된다.
     * @throws McpClientException 연결/프로토콜/도구 실패 시
     */
    String callTool(RemoteMcpServer server, String toolName, Map<String, Object> arguments, String userId);

    /**
     * <b>저장 전 값</b>으로 한 번 붙어 본다 — session 을 캐시에 남기지 않는다.
     *
     * <p>{@link #listTools} 와 갈라 두는 이유: 그쪽의 session·협상 version·재개지점 캐시는 전부
     * {@code server.getId()} 키다. 편집 중인 값을 그 키로 태우면 둘 중 하나가 된다 — 저장된 session 을
     * 재사용해 <b>편집분이 아닌 것을 시험</b>하거나, 편집분으로 만든 session 이 <b>실제 도구 호출에
     * 남는다</b>. 어느 쪽도 조용히 틀린다.
     *
     * <p>계약: 인자는 아직 저장되지 않았을 수 있다({@code id} 가 null 이어도 된다). 구현은 이 호출이
     * 남긴 session 상태를 <b>반드시</b> 스스로 치운다.
     *
     * @throws McpClientException 연결/프로토콜 실패 시
     */
    List<McpToolSpec> probeTools(RemoteMcpServer draft);

    /**
     * 캐시된 session 을 버리고 핸드셰이크를 다시 한다. 연결 관리자가 재연결 사이클을 시작할 때 부른다 —
     * 실패가 여기서 즉시 드러나야 backoff 를 걸 수 있다(호출 시점까지 미루면 실패가 안 보인다).
     */
    void reconnect(RemoteMcpServer server);

    /**
     * 이 서버로 연 session 을 사람 몫까지 전부 버린다. 연결 관리자가 워커를 멈출 때(설정이 바뀌었거나 서버가 빠졌을 때)
     * 부른다 — {@link #reconnect} 는 discovery session 만 다시 열어, 남겨 두면 사람마다의 다음 {@code tools/call} 이
     * 옛 설정에서 받은 session 과 협상 version 을 싣는다.
     */
    void release(Long serverId);

    /**
     * 서버→클라이언트 알림 채널을 열고 <b>끊길 때까지 blocking 으로 소비</b>한다. 정상 종료(서버가 스트림을
     * 닫음)면 그냥 반환하고, 그 외에는 던진다.
     *
     * <p><b>계약</b>: 호출 스레드를 무기한 점유한다 — 전용 스레드에서만 부를 것. 중단은 스레드 interrupt.
     *
     * @throws McpStreamUnsupportedException 서버가 수신 채널을 제공하지 않을 때(MCP 스펙상 허용된 응답).
     *                                       호출자는 폴링으로 내려가야 한다.
     * @throws McpClientException            연결/프로토콜 실패
     */
    void consumeNotifications(RemoteMcpServer server, McpNotificationListener listener);

    /** 수신 채널로 온 알림의 소비자. */
    interface McpNotificationListener {
        /** {@code notifications/tools/list_changed} — 도구 목록을 다시 받아야 한다. */
        void onToolListChanged(RemoteMcpServer server);
    }

    /** MCP 클라이언트 레벨 실패. */
    class McpClientException extends RuntimeException {
        public McpClientException(String message) {
            super(message);
        }

        public McpClientException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** 서버가 수신 채널(GET)을 제공하지 않음 — 실패가 아니라 폴링으로 내려가라는 신호. */
    class McpStreamUnsupportedException extends McpClientException {
        public McpStreamUnsupportedException(String message) {
            super(message);
        }
    }
}
