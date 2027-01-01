package com.daquv.quviagent.llm.auth;

import java.net.URI;
import java.util.Map;

/**
 * 요청이 나가기 직전에 인증 header 를 얹는다. 요청을 보낼 때마다(재시도 포함) 다시 불린다 — 서명 시각과 토큰 만료가
 * 그 순간을 기준으로 맞아야 하기 때문이다.
 */
@FunctionalInterface
public interface RequestSigner {

    RequestSigner NONE = (method, uri, body, headers) -> { };

    /**
     * @param body    wire 에 나가는 바이트 그대로(GET 은 빈 배열) — 서명이 그 해시를 싣는다
     * @param headers 제자리에서 고친다. 같은 이름의 header(운영자 header 포함)는 이 값으로 바뀐다
     */
    void sign(String method, URI uri, byte[] body, Map<String, String> headers);
}
