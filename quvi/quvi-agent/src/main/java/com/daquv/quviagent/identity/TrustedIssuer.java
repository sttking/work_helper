package com.daquv.quviagent.identity;

import java.util.EnumSet;
import java.util.Set;

/**
 * 배포가 신뢰하는 발급자 하나 — 신원 토큰의 {@code iss}·{@code aud} 와 서명 키를 읽을 곳.
 *
 * @param jwksUrl    비면 발급자의 OIDC metadata({@code /.well-known/openid-configuration})가 알려 주는 주소
 * @param audience   토큰의 {@code aud} 가 이 값을 담아야 한다 — 이 agent 의 면 하나를 가리키는 값
 * @param algorithms 받는 서명 알고리즘. 헤더의 {@code alg} 가 아니라 이 목록과 키의 종류가 정한다
 */
public record TrustedIssuer(String issuer, String jwksUrl, String audience, Set<JwtAlgorithm> algorithms) {

    public TrustedIssuer {
        if (issuer == null || issuer.isBlank() || audience == null || audience.isBlank()) {
            throw new IllegalArgumentException("issuer and audience are required");
        }
        jwksUrl = jwksUrl == null ? "" : jwksUrl.strip();
        algorithms = algorithms == null || algorithms.isEmpty() ? EnumSet.of(JwtAlgorithm.RS256)
                : EnumSet.copyOf(algorithms);
    }
}
