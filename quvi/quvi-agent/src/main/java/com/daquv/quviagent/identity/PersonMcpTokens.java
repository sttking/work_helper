package com.daquv.quviagent.identity;

import java.net.URI;
import java.util.Map;

import com.daquv.quviagent.mcp.McpConsentRequired;
import com.daquv.quviagent.mcp.McpKeyRequired;
import com.daquv.quviagent.mcp.RejectableToken;

/**
 * 한 사람이 한 MCP 서버를 부를 토큰 — 그 사람이 그 서버의 인가 서버에서 동의해 받은 grant 의 것이다. quring 은 그 토큰을 찍지도
 * 고치지도 않는다: 누가 무엇을 쥐었는지는 서버가 부를 때마다 스스로 읽는다. 토큰은 로그·이벤트에 옮기지 않는다.
 *
 * <p>계약: 요청마다 부른다 — 만료가 가까우면 refresh 하므로 받은 값을 담아 두지 않는다.
 */
public interface PersonMcpTokens {

    /**
     * @throws McpConsentRequired 그 사람에게 그 서버의 grant 가 없다 — 글에 그 사람이 동의를 시작할 주소가 있다
     * @throws McpKeyRequired     사람마다 자기 키로 부르는 서버인데 그 사람이 키를 등록하지 않았다
     */
    String token(String person, URI server);

    /**
     * 서버가 401 로 거절한 {@code sent} 대신 쓸 token. 대신할 길이 없으면 null.
     *
     * @throws McpConsentRequired 그 사람의 grant 가 서버에서 죽어 다시 동의를 받아야 한다
     */
    default String rejected(String person, URI server, String sent) {
        return null;
    }

    /** {@link #token} 이 준 {@code token} 을 그 서버로 가는 요청에 실을 헤더의 이름과 값. */
    default Map.Entry<String, String> header(URI server, String token) {
        return RejectableToken.bearer(token);
    }

    /** 요청마다 {@link #token} 을 읽고, 서버가 거절하면 {@link #rejected} 로 한 번 다시 받는 공급자. */
    default RejectableToken supplier(String person, URI server) {
        return new RejectableToken() {
            @Override
            public String get() {
                return token(person, server);
            }

            @Override
            public String rejected(String sent) {
                return PersonMcpTokens.this.rejected(person, server, sent);
            }

            @Override
            public Map.Entry<String, String> header(String token) {
                return PersonMcpTokens.this.header(server, token);
            }
        };
    }
}
