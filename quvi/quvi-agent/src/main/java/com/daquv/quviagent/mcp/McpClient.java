package com.daquv.quviagent.mcp;

import java.util.List;
import java.util.Map;

/**
 * MCP 서버의 도구를 쓰는 쪽. wire 디테일을 위쪽에서 가리는 경계다.
 *
 * <p>계약: 이 인터페이스를 부르는 곳은 릴레이의 게이트({@code relay.ToolGate}) 하나뿐이다 — 도구를 부르는 다른 길이
 * 생기면 쓰기 확인·감사·크기 상한을 건너뛴다.
 */
public interface McpClient {

    /** 뒤에 붙은 서버가 없는 자리 — 내는 도구도 Semantic Context 도 없다. */
    static McpClient none() {
        return new McpClient() {
            @Override
            public List<McpToolSpec> listTools() {
                return List.of();
            }

            @Override
            public McpCallResult call(String toolName, Map<String, Object> arguments, McpAnswer answer) {
                throw new McpClientException("no MCP server is attached; there is no tool " + toolName);
            }
        };
    }

    /** {@code tools/list} — 서버가 지금 내놓는 도구. 런타임에 부를 때마다 새로 발견한다. */
    List<McpToolSpec> listTools();

    /**
     * {@code tools/call} — 도구 하나를 실행한다. 서버가 사람의 결정을 요구하면 {@link McpCallResult.InputRequired} 로 멈춘다.
     *
     * @param answer 앞서 받은 물음에 대한 사람의 답. 첫 호출이면 null
     * @throws McpClientException 연결·프로토콜 실패, 또는 서버가 도구 실행 오류({@code isError})로 답했을 때
     */
    McpCallResult call(String toolName, Map<String, Object> arguments, McpAnswer answer);

    /**
     * {@code prompts/list} — 서버가 내놓는 prompt. 서버가 prompt 를 내지 않거나 읽지 못하면 빈 목록이다(던지지 않는다).
     */
    default List<McpPrompt> listPrompts() {
        return List.of();
    }

    /**
     * 서버가 표준 자리({@code instructions}·Skills 확장)로 내놓은 Semantic Context. 서버가 그것을 광고하지 않거나 읽지 못하면
     * 던지지 않고 있는 만큼만 돌려준다 — 광고 없음은 실패가 아니다.
     */
    default McpContext readContext() {
        return McpContext.NONE;
    }

    /**
     * {@code resources/read} — {@link McpContext#skills()} 가 알린 {@code skill://} 자원의 본문.
     *
     * @throws McpClientException 읽지 못했을 때, 또는 {@code skill://} 이 아닌 주소를 받았을 때
     */
    default String readSkill(String uri) {
        throw new McpClientException("이 MCP 클라이언트는 Skill 을 읽지 않는다");
    }

    /**
     * {@code resources/read} — 도구가 {@link McpCallResult.ResourceLink} 로 내준 자원의 내용. 글이면 UTF-8 바이트, {@code blob} 이면
     * 푼 바이트다.
     *
     * @throws McpClientException 읽지 못했을 때 — 서버가 그 자원을 거절했으면 JSON-RPC 오류가 실린다
     */
    default Resource readResource(String uri) {
        throw new McpClientException("이 MCP 클라이언트는 자원을 읽지 않는다");
    }

    /** {@link #readResource(String)} 를 그 이름의 서버에서 — 붙은 서버가 하나면 이름을 보지 않는다. */
    default Resource readResource(String server, String uri) {
        return readResource(uri);
    }

    /**
     * 읽은 자원 하나.
     *
     * @param fileName 서버가 {@code _meta} 에 실은 파일 이름. 없으면 null
     */
    record Resource(byte[] bytes, String mimeType, String fileName) {
    }

    /** 서버가 자원의 구독({@code capabilities.resources.subscribe})을 내놓는가 — 부를 때마다 서버에 묻는다. */
    default boolean offersSubscription() {
        return false;
    }

    /**
     * 자원 하나가 바뀔 때마다 알려 달라고 서버에 구독한다 — 서버가 받아들인 뒤에 돌아온다. 끊긴 구독은 다시 잇지 않는다: {@link
     * Updates#closed} 를 받은 쪽이 새로 구독하고, 끊긴 사이의 바뀜은 스스로 다시 읽어 안다(표준에 놓친 알림을 다시 받는 길이 없다).
     *
     * @throws McpClientException 구독하지 못했을 때
     */
    default Subscription subscribe(String uri, Updates updates) {
        throw new McpClientException("이 MCP 클라이언트는 자원을 구독하지 않는다");
    }

    /** 살아 있는 구독 하나. */
    interface Subscription extends AutoCloseable {

        /** 두 번 불러도 된다. 스스로 닫은 구독은 {@link Updates#closed} 를 부르지 않는다. */
        @Override
        void close();
    }

    /** 구독이 전하는 것 — 연결의 스레드에서 불린다. 막지 않는다. */
    interface Updates {

        void updated();

        /** 서버가 끝냈거나 연결이 끊겼다. 많아야 한 번 온다. */
        void closed(String reason);
    }

    /**
     * 서버가 스스로 밝힌 이름 — {@code initialize}(session 없는 revision 이면 {@code server/discover})의 {@code serverInfo.name}.
     *
     * @throws McpClientException 읽지 못했거나 서버가 이름을 밝히지 않았을 때
     */
    default String serverName() {
        throw new McpClientException("this MCP client does not read the server's name");
    }

    /**
     * 마지막 {@link #listTools} 에서 목록을 내지 못한 서버 — 붙은 서버가 여럿일 때 그 서버의 도구 없이(또는 그 서버가 지난번에 낸
     * 목록으로) 목록을 냈으면 여기 남는다. 서버 하나에 붙은 클라이언트는 목록을 못 받으면 던지므로 늘 비어 있다 — 릴레이의 것
     * ({@link ReusedReads#of})만 하나여도 던지지 않고 여기 남긴다.
     */
    default List<McpListFailure> listFailures() {
        return List.of();
    }

    /**
     * 마지막 {@link #listTools} 에서 그 사람의 동의가 없어 빠진 서버 — 붙은 서버가 여럿이고 동의한 서버가 하나라도 있어 그 서버들로
     * 목록을 냈을 때만 남는다. 모두 동의가 없으면 {@link McpConsentRequired} 를 던지고, 서버 하나에 붙은 클라이언트도 던지므로 늘
     * 비어 있다.
     */
    default List<McpConsentRequired> consentPending() {
        return List.of();
    }

    /** 마지막 {@link #listTools} 에서 PC 를 거쳐 닿지 못해 빠진 서버. */
    default List<McpPcUnreached> pcUnreached() {
        return List.of();
    }

    /**
     * 마지막 {@link #listTools} 가 낸 도구 이름 → 그 도구를 낸 서버의 이름. 붙은 서버가 하나면 비어 있다 — 도구가 모두 그 서버의 것이다.
     */
    default Map<String, String> toolServers() {
        return Map.of();
    }

    /** 붙은 서버들의 이름 — 목록을 못 냈거나 빠진 서버도 든다. 여럿을 묶은 것이 아니면 비어 있다. */
    default List<String> attachedServers() {
        return List.of();
    }

    /** 모델이 보는 도구 이름 → 서버가 스스로 붙인 이름. 서버의 머리가 붙었을 때만 다르다. */
    default String ownToolName(String exposed) {
        return exposed;
    }

    /**
     * 도구 하나를 낸 서버.
     *
     * @param name 등록된 이름
     * @param host 그 서버의 주소의 host
     */
    record ToolSource(String name, String host) {
    }

    /** 이 도구가 어느 서버의 것인지 사람에게 말해야 할 때의 그 서버. 말할 것이 없으면(붙은 서버가 하나이고 도구가 제 이름으로 섰다) null. */
    default ToolSource sourceOf(String exposed) {
        return null;
    }

    /** 서버가 연 session 을 놓는다. 두 번 불러도 된다. */
    default void close() {
    }
}
