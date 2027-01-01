package com.daquv.quvi.config.security;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

/**
 * API key + {@code X-Quvi-User-Id} 로 선 인증. 신원을 세운 주체가 앞단(web_quvi)이라는 표식이다 —
 * 그 앞단은 Request Attribute 도 같은 요청에 싣는다. session 으로 선 신원은 Request Attribute 를 스스로
 * 적어 보낼 수 있어, 둘을 같은 주체가 세웠다고 말할 수 없다.
 */
public class ApiKeyAuthenticationToken extends UsernamePasswordAuthenticationToken {

    public ApiKeyAuthenticationToken(QuviUserDetails principal) {
        super(principal, null, principal.getAuthorities());
    }
}
