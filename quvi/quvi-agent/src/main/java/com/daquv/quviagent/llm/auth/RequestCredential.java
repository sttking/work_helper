package com.daquv.quviagent.llm.auth;

/**
 * API key 대신 요청마다 새로 만드는 인증의 자격증명 — 등록한 공급자 자격의 {@code type} 이 정한다.
 * 고정 key 와 달리 만료가 있거나(Entra ID 토큰) 요청마다 서명이 달라(SigV4) 설정값을 그대로 header 에 실을 수 없다.
 */
public sealed interface RequestCredential permits EntraIdCredential, AwsSigV4Credential {
}
