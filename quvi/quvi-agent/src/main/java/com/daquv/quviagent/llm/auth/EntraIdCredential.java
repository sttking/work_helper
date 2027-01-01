package com.daquv.quviagent.llm.auth;

/**
 * Azure 서비스 주체(client credentials). {@link EntraTokenSource} 의 캐시 key 이기도 하다 — 등록한 자격에서 secret 을
 * 바꾸면 다른 key 가 되어 새 토큰을 받는다.
 */
public record EntraIdCredential(String tenantId, String clientId, String clientSecret,
                                String scope, String authorityHost) implements RequestCredential {

    public static final String DEFAULT_SCOPE = "https://cognitiveservices.azure.com/.default";
    public static final String DEFAULT_AUTHORITY_HOST = "https://login.microsoftonline.com";

    public EntraIdCredential {
        scope = scope == null || scope.isBlank() ? DEFAULT_SCOPE : scope;
        authorityHost = authorityHost == null || authorityHost.isBlank() ? DEFAULT_AUTHORITY_HOST
                : authorityHost.replaceAll("/+$", "");
    }

    // record 기본 toString 은 secret 을 그대로 찍는다 — config 가 로그에 실려도 새지 않게 막는다.
    @Override
    public String toString() {
        return "EntraIdCredential[tenantId=" + tenantId + ", clientId=" + clientId + ", scope=" + scope + "]";
    }
}
