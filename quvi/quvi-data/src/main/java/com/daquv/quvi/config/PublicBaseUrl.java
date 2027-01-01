package com.daquv.quvi.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 외부 client 와 사람이 닿는 이 배포의 공개 주소 — {@code quvi.public-base-url} 을 읽는 유일한 자리.
 *
 * <p>함정: 이 키를 다른 자리에서 {@code @Value} 로 다시 읽지 말고 이 bean 을 받을 것 — 자리마다 기본값이 복사돼 하나를
 * 고칠 때 나머지가 갈린다.
 */
@Component
public class PublicBaseUrl {

    private final String value;

    public PublicBaseUrl(@Value("${quvi.public-base-url:http://localhost:8199}") String configured) {
        this.value = configured.endsWith("/") ? configured.substring(0, configured.length() - 1) : configured;
    }

    /** 끝 {@code /} 가 없다 — {@code /} 로 시작하는 경로를 그대로 붙인다. */
    public String value() {
        return value;
    }
}
