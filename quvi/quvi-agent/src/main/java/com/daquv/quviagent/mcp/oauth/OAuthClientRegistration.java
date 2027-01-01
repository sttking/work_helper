package com.daquv.quviagent.mcp.oauth;

import java.util.Optional;

/**
 * Dynamic Client Registration(DCR)이나 CIMD를 지원하지 않는 외부 OAuth 2.1 인가 서버에 대해
 * 관리자가 사전에 발급받아 등록해 둔 client_id / client_secret / scope.
 */
public record OAuthClientRegistration(String clientId, String clientSecret, String scope) {

    @FunctionalInterface
    public interface Lookup {
        Lookup NONE = serverUrl -> Optional.empty();

        Optional<OAuthClientRegistration> find(String serverUrl);
    }
}
