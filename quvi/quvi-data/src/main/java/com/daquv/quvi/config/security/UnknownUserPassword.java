package com.daquv.quvi.config.security;

import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * 없는 id 로 온 로그인에도 비밀번호 검사 한 번만큼의 시간을 쓴다. 있는 id 는 PBKDF2 를 돌고 없는 id 는 조회 한 번에 끝나면, 응답
 * 시간으로 어느 id 가 있는지 드러나 실패 횟수로 멈추는 것(AR-I4b)이 숨기려던 것을 시간이 알려 준다.
 */
public final class UnknownUserPassword {

    private static volatile String dummyHash;

    private UnknownUserPassword() {
    }

    /** 결과는 늘 false — 쓰는 것은 걸린 시간뿐이다. */
    public static boolean check(PasswordEncoder encoder, CharSequence rawPassword) {
        String hash = dummyHash;
        if (hash == null) {
            hash = encoder.encode("unknown-user-timing-equalizer");
            dummyHash = hash;
        }
        encoder.matches(rawPassword == null ? "" : rawPassword, hash);
        return false;
    }
}
