package com.daquv.quvi.config.security;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 로컬 비밀번호가 없는 계정(federated 사용자)의 비밀번호 로그인도 없는 id 처럼 PBKDF2 검사 한 번을 돈다.
 * 바로 거절하면 응답 시간으로 어느 id 가 그런 계정인지 드러난다.
 */
class AccountWithoutLocalPasswordCostsAPasswordCheckTest {

    @Test
    void anEmptyStoredHashStillRunsAPbkdf2Check() {
        List<String> storedHashes = new ArrayList<>();
        PBKDF2PasswordEncoder encoder = new PBKDF2PasswordEncoder() {
            @Override
            public boolean matches(CharSequence rawPassword, String encodedPassword) {
                storedHashes.add(encodedPassword);
                return super.matches(rawPassword, encodedPassword);
            }
        };

        assertThat(encoder.matches("guess", "")).isFalse();
        assertThat(encoder.matches("guess", null)).isFalse();

        // 빈 값·null 로 들어온 두 번마다, 실제 해시를 상대로 한 검사가 한 번씩 더 돈다.
        assertThat(storedHashes).hasSize(4);
        assertThat(storedHashes.stream().filter(h -> h != null && !h.isEmpty())).hasSize(2);
    }
}
