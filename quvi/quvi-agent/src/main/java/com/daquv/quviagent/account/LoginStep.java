package com.daquv.quviagent.account;

/**
 * 로그인의 다음 걸음. {@code SIGNED_IN} 이면 {@code sessionCookie} 가 있고, 나머지는 다음 단계에 낼 {@code ticket} 이 있다.
 *
 * <p>계약: {@code sessionCookie} 는 응답 본문에 싣지 않는다 — HttpOnly 쿠키로만 나간다.
 */
public record LoginStep(Kind kind, String ticket, String sessionCookie) {

    public enum Kind { SIGNED_IN, SECOND_FACTOR, ENROLL_SECOND_FACTOR, CHANGE_PASSWORD }

    static LoginStep signedIn(String cookie) {
        return new LoginStep(Kind.SIGNED_IN, null, cookie);
    }

    static LoginStep next(Kind kind, String ticket) {
        return new LoginStep(kind, ticket, null);
    }
}
