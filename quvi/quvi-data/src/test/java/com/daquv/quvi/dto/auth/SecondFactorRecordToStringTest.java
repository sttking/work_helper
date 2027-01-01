package com.daquv.quvi.dto.auth;

import com.daquv.quvi.service.auth.secondfactor.SecondFactor;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — #7013 (2026-11-23): 2차 인증 요청·응답 record 의 기본 {@code toString()} 이 등록 비밀·등록 주소·복구
 * 코드·증표·코드를 그대로 찍어, Spring web 로그를 DEBUG 로 올리면 본문과 함께 평문으로 남을 수 있었다.
 */
class SecondFactorRecordToStringTest {

    private static final String SECRET = "JBSWY3DPEHPK3PXP";
    private static final String URI = "otpauth://totp/quvi:user1?secret=" + SECRET;
    private static final String TOKEN = "sf1.token-abc";
    private static final String OTP = "123456";
    private static final List<String> CODES = List.of("rc-aaaa-1111", "rc-bbbb-2222");

    @Test
    void verifyHidesTokenAndCode() {
        String text = new SecondFactorRequests.Verify(TOKEN, OTP).toString();

        assertThat(text).doesNotContain(TOKEN).doesNotContain(OTP);
    }

    @Test
    void challengeAndOtpHideTheirValues() {
        assertThat(new SecondFactorRequests.Challenge(TOKEN).toString()).doesNotContain(TOKEN);
        assertThat(new SecondFactorRequests.Otp(OTP).toString()).doesNotContain(OTP);
    }

    @Test
    void provisioningHidesSecretAndUri() {
        assertThat(new SecondFactorRequests.Provisioning(SECRET, URI).toString())
                .doesNotContain(SECRET).doesNotContain("otpauth://");
        assertThat(new SecondFactor.Provisioning(SECRET, URI).toString())
                .doesNotContain(SECRET).doesNotContain("otpauth://");
    }

    @Test
    void recoveryCodesAreHidden() {
        assertThat(new SecondFactorRequests.RecoveryCodes(CODES).toString())
                .doesNotContain(CODES.get(0)).doesNotContain(CODES.get(1));

        String login = new SecondFactorRequests.EnrollLogin("user1", false, CODES).toString();
        assertThat(login).contains("user1").doesNotContain(CODES.get(0)).doesNotContain(CODES.get(1));
    }
}
