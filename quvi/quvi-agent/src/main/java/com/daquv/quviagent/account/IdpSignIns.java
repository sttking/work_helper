package com.daquv.quviagent.account;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * IdP 로그인마다 그 ID token 의 클레임으로 계정의 것을 다시 맞추는 기능 — 역할 매핑이 맞춰진 뒤, 로그인 세션이 열리기 전에 불린다.
 */
public interface IdpSignIns {

    void signedIn(String userId, JsonNode claims);
}
