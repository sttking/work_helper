package com.daquv.quvi.client.egress;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

import com.daquv.quvi.config.EgressTlsConfig;

/**
 * Purpose: invariant — outbound TLS 검증 skip 의 설정 입구는 {@code app.egress.insecure-tls} 하나다.
 * 값은 yml 에서 한 번 실려야 한다 — 코드가 env 를 직접 읽으면 env 를 못 주는 WAR 배포에서 한쪽만 풀린다.
 * (env 직접 읽기 금지의 전수 잠금은 {@code script/check_env_entry.py}.)
 *
 * <p>{@code @Isolated}: 플래그({@link EgressTls})는 JVM 전역이고, 켜진 bind 는 JVM 전역 hostname property 도 켠다.
 *
 * Rule: ET-I2, ET-C1
 */
@Isolated
class EgressTlsSingleEntryTest {

    private static final String HOSTNAME_PROPERTY = "jdk.internal.httpclient.disableHostnameVerification";

    private static String hostnameBefore;

    @BeforeAll
    static void saveHostnameProperty() {
        hostnameBefore = System.getProperty(HOSTNAME_PROPERTY);
    }

    @AfterEach
    void reset() {
        EgressTls.configure(false);
    }

    @AfterAll
    static void restoreHostnameProperty() {
        if (hostnameBefore == null) System.clearProperty(HOSTNAME_PROPERTY);
        else System.setProperty(HOSTNAME_PROPERTY, hostnameBefore);
    }

    @Test
    void skipIsOffUntilConfigured() {
        assertThat(EgressTls.insecureEnabled()).isFalse();
    }

    @Test
    void bindingTheYmlValueDecidesSkip() {
        EgressTlsConfig config = new EgressTlsConfig();
        ReflectionTestUtils.setField(config, "insecureTls", "true");
        ReflectionTestUtils.invokeMethod(config, "bind");
        assertThat(EgressTls.insecureEnabled()).isTrue();

        ReflectionTestUtils.setField(config, "insecureTls", "false");
        ReflectionTestUtils.invokeMethod(config, "bind");
        assertThat(EgressTls.insecureEnabled()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"1", "yes", "on", "", "TRUE "})
    void onlyTrueTurnsSkipOn(String value) {
        EgressTlsConfig config = new EgressTlsConfig();
        ReflectionTestUtils.setField(config, "insecureTls", value);
        ReflectionTestUtils.invokeMethod(config, "bind");
        assertThat(EgressTls.insecureEnabled()).isFalse();
    }

    @Test
    void trueIsCaseInsensitive() {
        EgressTlsConfig config = new EgressTlsConfig();
        ReflectionTestUtils.setField(config, "insecureTls", "True");
        ReflectionTestUtils.invokeMethod(config, "bind");
        assertThat(EgressTls.insecureEnabled()).isTrue();
    }
}
