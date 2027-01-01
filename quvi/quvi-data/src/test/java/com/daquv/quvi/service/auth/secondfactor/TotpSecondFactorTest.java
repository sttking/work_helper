package com.daquv.quvi.service.auth.secondfactor;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.OptionalLong;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * boundary — 인증 앱(Google Authenticator 등)이 만드는 코드와 맞아야 한다.
 */
class TotpSecondFactorTest {

    // RFC 6238 부록 B 의 SHA1 시험 비밀 "12345678901234567890" 과 기대 코드(8자리의 끝 6자리).
    private static final String RFC_SECRET = Base32.encode("12345678901234567890".getBytes(StandardCharsets.US_ASCII));

    private static TotpSecondFactor at(long epochSecond) {
        return new TotpSecondFactor("quvi", Clock.fixed(Instant.ofEpochSecond(epochSecond), ZoneOffset.UTC));
    }

    @Test
    void matchesTheRfc6238ReferenceVectors() {
        // 59초 → 94287082, 1111111109초 → 07081804, 2000000000초 → 69279037 (끝 6자리)
        assertThat(at(59).verify(RFC_SECRET, "287082", 0)).isPresent();
        assertThat(at(1111111109L).verify(RFC_SECRET, "081804", 0)).isPresent();
        assertThat(at(2000000000L).verify(RFC_SECRET, "279037", 0)).isPresent();
    }

    @Test
    void refusesAWrongCodeAndAMalformedOne() {
        TotpSecondFactor totp = at(59);
        assertThat(totp.verify(RFC_SECRET, "000000", 0)).isEmpty();
        assertThat(totp.verify(RFC_SECRET, "28708", 0)).isEmpty();
        assertThat(totp.verify(RFC_SECRET, "abcdef", 0)).isEmpty();
        assertThat(totp.verify(RFC_SECRET, null, 0)).isEmpty();
    }

    @Test
    void acceptsOneStepOfClockDriftButNotTwo() {
        // 코드는 59초(단계 1)의 것이다. 단계 2(60~89초)는 한 칸 뒤라 받는다, 단계 3(90초~)은 두 칸 뒤라 거절한다.
        assertThat(at(60).verify(RFC_SECRET, "287082", 0)).isPresent();
        assertThat(at(90).verify(RFC_SECRET, "287082", 0)).isEmpty();
    }

    @Test
    void aCodeAlreadyUsedCannotBeUsedAgain() {
        TotpSecondFactor totp = at(59);
        OptionalLong step = totp.verify(RFC_SECRET, "287082", 0);

        assertThat(step).isPresent();
        assertThat(totp.verify(RFC_SECRET, "287082", step.getAsLong())).isEmpty();
    }

    @Test
    void provisioningUriCarriesTheSecretAndNamesTheApp() {
        SecondFactor.Provisioning p = new TotpSecondFactor("My Quvi", Clock.systemUTC()).provision("a@b.com");

        assertThat(p.secret()).hasSize(32).matches("[A-Z2-7]+");
        assertThat(p.uri()).startsWith("otpauth://totp/My%20Quvi:a%40b.com?secret=" + p.secret())
                .contains("issuer=My%20Quvi", "digits=6", "period=30");
    }

    @Test
    void base32RoundTrips() {
        byte[] raw = {1, 2, 3, 4, 5, (byte) 250, 99};
        assertThat(Base32.decode(Base32.encode(raw))).containsExactly(raw);
    }
}
