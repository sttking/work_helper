package com.daquv.quviagent.mcp;

import java.util.Map;
import java.util.function.Supplier;

/**
 * 서버가 거절할 수 있는 bearer 의 공급자 — {@link HttpMcpClient} 는 401 을 받으면 보낸 token 을 여기 돌려주고 받은 token 으로 한 번만
 * 다시 보낸다.
 */
public interface RejectableToken extends Supplier<String> {

    /**
     * 서버가 401 로 거절한 {@code sent} 를 대신할 token. 대신할 것이 없으면 null — 부르는 쪽은 401 을 그대로 실패로 둔다.
     *
     * @throws McpConsentRequired 그 사람의 grant 가 죽어 다시 동의를 받아야 한다
     */
    String rejected(String sent);

    /** {@code token} 을 실을 헤더의 이름과 값. */
    default Map.Entry<String, String> header(String token) {
        return bearer(token);
    }

    static Map.Entry<String, String> bearer(String token) {
        return Map.entry("Authorization", "Bearer " + token);
    }
}
