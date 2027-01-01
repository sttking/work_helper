package com.daquv.quvi.config.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * web_quvi 로그 push 가 받는 API key 는 web_quvi 가 안쪽 홉에 싣는 이 배포의 key 하나다.
 * 다른 key 는 REST 위임용이라 web_quvi 로그 ring 에 줄을 쓰게 두지 않는다.
 *
 * <p>계약: 값이 비면 web_quvi 가 없는 배포다 — 기동은 하고 로그 push 문이 닫힌다(어느 key 도 받지 않는다). web_quvi 와 함께 쓰는
 * 배포는 web_quvi 가 쓰는 {@code QUVI_API_KEY} 와 같은 값을 quvi 에도 주입한다. 이 key 를 REST 위임하는 외부 시스템과 나눠 쓰면 이
 * 게이트는 그 시스템을 막지 못한다.
 */
@Component
public class ConsoleHopKey {

    // 여기 쓰인 줄은 getLog·Slow Log 가 web_quvi 의 줄로 읽는다 — 위임용 key 가 쓰면 web_quvi 오류를 위조한다.
    public static final RequestMatcher LOG_PUSH_MATCHER = new AntPathRequestMatcher("/internal/logs/**");

    // null 이면 문이 닫혀 있다.
    private final byte[] key;

    public ConsoleHopKey(@Value("${app.quvibot.hop-api-key:}") String key) {
        this.key = key == null || key.isBlank() ? null : key.getBytes(StandardCharsets.UTF_8);
    }

    public boolean accepts(String presented) {
        if (key == null || presented == null) {
            return false;
        }
        // 길이·내용 모두 시간차로 새지 않게 — MessageDigest.isEqual 은 상수 시간 비교다.
        return MessageDigest.isEqual(key, presented.getBytes(StandardCharsets.UTF_8));
    }
}
