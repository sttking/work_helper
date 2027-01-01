package com.daquv.quviagent.identity;

import java.util.Optional;

/** 받을 수 있는 JWS 서명 알고리즘. 키의 종류(RSA·P-256·Ed25519)가 그중 하나를 정한다. */
public enum JwtAlgorithm {
    RS256("SHA256withRSA"),
    // JWS 의 ECDSA 서명은 R||S 64바이트다 — JDK 기본 SHA256withECDSA 는 DER 을 기대한다.
    ES256("SHA256withECDSAinP1363Format"),
    EdDSA("Ed25519");

    private final String jca;

    JwtAlgorithm(String jca) {
        this.jca = jca;
    }

    String jca() {
        return jca;
    }

    /** JOSE 이름은 대소문자를 가린다. */
    static Optional<JwtAlgorithm> ofHeader(String alg) {
        for (JwtAlgorithm a : values()) {
            if (a.name().equals(alg)) {
                return Optional.of(a);
            }
        }
        return Optional.empty();
    }
}
