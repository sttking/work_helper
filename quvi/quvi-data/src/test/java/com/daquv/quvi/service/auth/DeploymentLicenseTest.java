package com.daquv.quvi.service.auth;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — License 가 기한 안이면 서비스하고, 기한 그날(Asia/Seoul)이 끝나는 순간부터 켜져 있던 instance 도 거절한다.
 *          없으면(커밋이 박힌 빌드) · 서명이 틀리면(어느 빌드든) 거절한다. 기한이 지난 뒤 새 License 로 다시 켜면 그대로 서비스한다.
 *          켜진 채 시계를 되돌려도 만료는 풀리지 않는다. 거절 문구는 기한·배포처·할 일을 적는다.
 *
 * Rule: DEP-D23
 */
class DeploymentLicenseTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static Supplier<PublicKey> key;
    private static String acme;

    @BeforeAll
    static void fixture() throws Exception {
        PublicKey k = KeyFactory.getInstance("ML-DSA").generatePublic(new X509EncodedKeySpec(
                Base64.getDecoder().decode(LicenseTest.fixture("test-mldsa65.pub"))));
        key = () -> k;
        acme = LicenseTest.fixture("acme-2027-12-31.license");
    }

    @Test
    void servesThroughTheLastDayAndRefusesFromTheNextWithoutARestart() {
        MovableClock clock = new MovableClock(at(2027, 12, 31, 23, 59, 59));
        DeploymentLicense license = new DeploymentLicense(acme, key, false, clock);

        assertThat(license.refusal()).isNull();
        assertThat(license.status()).isEqualTo("valid");
        assertThat(license.daysLeft()).contains(0L);

        clock.set(at(2028, 1, 1, 0, 0, 0));
        assertThat(license.refusal()).contains("2027-12-31 에 만료", "Acme 본사 운영", "QUVI_LICENSE", "재기동");
        assertThat(license.status()).isEqualTo("expired");
    }

    @Test
    void turningTheClockBackWhileRunningDoesNotLiftTheExpiry() {
        MovableClock clock = new MovableClock(at(2028, 1, 2, 9, 0, 0));
        DeploymentLicense license = new DeploymentLicense(acme, key, false, clock);
        assertThat(license.serving()).isFalse();

        clock.set(at(2027, 6, 1, 9, 0, 0));
        assertThat(license.serving()).isFalse();
    }

    @Test
    void aNewLicenseAfterTheExpiryServesAgain() throws Exception {
        Clock afterExpiry = Clock.fixed(at(2028, 1, 2, 9, 0, 0), ZoneOffset.UTC);
        assertThat(new DeploymentLicense(acme, key, false, afterExpiry).serving()).isFalse();

        DeploymentLicense renewed = new DeploymentLicense(LicenseTest.fixture("acme-2028-12-31.license"), key, false,
                afterExpiry);
        assertThat(renewed.serving()).isTrue();
        assertThat(renewed.license().orElseThrow().note()).isEqualTo("2028 갱신");
    }

    @Test
    void withoutALicenseOnlyADevelopmentBuildServes() {
        Clock clock = Clock.fixed(at(2027, 3, 2, 12, 0, 0), ZoneOffset.UTC);

        DeploymentLicense shipped = new DeploymentLicense("", key, false, clock);
        DeploymentLicense development = new DeploymentLicense(null, key, true, clock);

        assertThat(shipped.refusal()).contains("License 가 없습니다", "QUVI_LICENSE");
        assertThat(shipped.status()).isEqualTo("missing");
        assertThat(development.refusal()).isNull();
        assertThat(development.status()).isEqualTo("development");
    }

    @Test
    void aWrongLicenseIsRefusedOnEveryBuild() {
        Clock clock = Clock.fixed(at(2027, 3, 2, 12, 0, 0), ZoneOffset.UTC);

        DeploymentLicense tampered = new DeploymentLicense(acme.replace('A', 'B'), key, true, clock);

        assertThat(tampered.refusal()).contains("License 를 받지 않습니다");
        assertThat(tampered.status()).isEqualTo("invalid");
    }

    @Test
    void aDeploymentThatCannotVerifyRefuses() {
        Supplier<PublicKey> unavailable = () -> {
            throw new IllegalStateException("이 JDK 에는 ML-DSA 가 없다");
        };

        assertThat(new DeploymentLicense(acme, unavailable, false, Clock.systemUTC()).refusal()).contains("ML-DSA");
    }

    private static Instant at(int y, int m, int d, int h, int min, int s) {
        return ZonedDateTime.of(y, m, d, h, min, s, 0, SEOUL).toInstant();
    }

    static final class MovableClock extends Clock {
        private final AtomicReference<Instant> now;

        MovableClock(Instant start) {
            now = new AtomicReference<>(start);
        }

        void set(Instant instant) {
            now.set(instant);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now.get();
        }
    }
}
