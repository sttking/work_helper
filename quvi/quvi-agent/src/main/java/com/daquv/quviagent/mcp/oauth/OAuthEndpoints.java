package com.daquv.quviagent.mcp.oauth;

import java.util.List;

/**
 * 인가 서버의 metadata(RFC 8414)에서 쓰는 것.
 *
 * @param registrationEndpoint 없으면 null — Dynamic Client Registration 을 받지 않는 서버
 * @param metadataDocuments    {@code client_id_metadata_document_supported} — client 의 문서 주소를 client id 로 받는다
 */
record OAuthEndpoints(String issuer, String authorizationEndpoint, String tokenEndpoint, String registrationEndpoint,
                      boolean metadataDocuments, List<String> codeChallengeMethodsSupported) {

    boolean supportsS256() {
        return codeChallengeMethodsSupported != null && codeChallengeMethodsSupported.contains("S256");
    }
}
