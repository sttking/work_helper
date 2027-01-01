package com.daquv.quviagent.contract;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * invariant — 만들어 준 비밀번호나 Signup Code 를 담은 답은 문자열 형태로 비밀을 드러내지 않는다 (DEBUG 로그가 본문을 문자열로 남긴다).
 *
 * Rule: PID-I13
 */
class PeopleApiSecretTextTest {

    private static final String SECRET = "s3cret-value-123";

    @Test
    void answersThatCarryAnIssuedSecretPrintNoSecret() {
        var signupCode = new PeopleApi.SignupCode("1", null, null, null, null, null, null, null, null, null, null, null,
                null);
        var account = new PeopleApi.Account("1", "user1", null, null, null, null, null, null, null, null, null, null,
                null, null, null, null);

        assertThat(new PeopleApi.AccountIssued(account, SECRET).toString()).doesNotContain(SECRET);
        assertThat(new PeopleApi.PasswordIssued(SECRET).toString()).doesNotContain(SECRET);
        assertThat(new PeopleApi.SignupCodeIssued(SECRET, signupCode).toString()).doesNotContain(SECRET);
        assertThat(new IdpApi.ScimTokenIssued(SECRET, 1L, "https://quring.example/scim/v2").toString())
                .doesNotContain(SECRET);
    }
}
