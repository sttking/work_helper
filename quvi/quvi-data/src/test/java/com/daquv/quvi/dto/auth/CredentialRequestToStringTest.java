package com.daquv.quvi.dto.auth;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — #2614 (2026-10-30): Spring web 로그를 DEBUG 로 올리면 {@code @RequestBody} 로 읽은 요청이
 * {@code toString()} 그대로 찍혀, 로그인·비밀번호 변경·사용자 등록·가입 요청의 비밀번호가 평문으로 로그에 남을 수 있었다.
 */
class CredentialRequestToStringTest {

    private static final String SECRET = "s3cret-pw-123";

    @Test
    void loginRequestHidesPassword() {
        String text = new LoginRequestDto("user1", SECRET).toString();

        assertThat(text).contains("user1").doesNotContain(SECRET);
    }
}
