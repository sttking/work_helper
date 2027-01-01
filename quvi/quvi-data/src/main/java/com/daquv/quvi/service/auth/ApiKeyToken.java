package com.daquv.quvi.service.auth;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

import com.daquv.quvi.util.Hashes;

/**
 * 서명된 API key 문자열(V2 {@code uuid.exp.installationId.sig}, V3 {@code uuid.exp.v3.alg.sig})에서 DB 에 남기는 값을 뽑는다.
 * 전문은 남기지 않는다.
 *
 * <p>계약: 이 해시는 키 서명이 아니라 <b>조회 키</b>다. 서명 검증은 들어온 token 에 대해 따로 한다. key 에 salt 를 쓰지
 * 않는 것도 같은 이유다 — 동치 조회가 되어야 하고, token 은 서명된 고엔트로피 값이라 사전 공격 대상이 아니다.
 */
public final class ApiKeyToken {

    /** 목록에서 알아볼 앞부분의 길이. V2·V3 모두 uuid 로 시작하는 포맷이라 이 정도면 키를 가린다. */
    public static final int PREFIX_LENGTH = 12;

    private ApiKeyToken() {
    }

    /** SHA-256 hex (64자, 소문자). */
    public static String hash(String token) {
        return Hashes.sha256Hex(token);
    }

    public static String prefix(String token) {
        return token.length() <= PREFIX_LENGTH ? token : token.substring(0, PREFIX_LENGTH);
    }

    /** 서명된 exp(epoch seconds)를 시각으로. 무기한(0)이거나 읽을 수 없으면 null. */
    public static LocalDateTime expiryOf(String token) {
        String[] parts = token.split("\\.");
        // 두 포맷 모두 exp 는 두 번째 조각이다.
        if (parts.length != 4 && parts.length != 5) {
            return null;
        }
        try {
            long exp = Long.parseLong(parts[1]);
            return exp == 0 ? null : LocalDateTime.ofInstant(Instant.ofEpochSecond(exp), ZoneId.systemDefault());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
