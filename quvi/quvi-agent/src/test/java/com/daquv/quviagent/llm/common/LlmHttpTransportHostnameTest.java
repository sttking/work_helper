package com.daquv.quviagent.llm.common;

import com.daquv.quviagent.llm.egress.EgressTls;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;

import java.net.http.HttpClient;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 검증하는 LLM client(공인 CA provider)는 검증 skip 플래그가 켜져도 hostname 검증이 살아 있다.
 *
 * <p>{@code @Isolated}: 플래그가 켜면 JVM 전역 hostname property 가 켜지고 {@link EgressTls} 는 JVM 전역이다.
 *
 * Rule: ET-I3
 */
@Isolated
class LlmHttpTransportHostnameTest {

    private static final String HOSTNAME_PROPERTY = "jdk.internal.httpclient.disableHostnameVerification";

    @AfterEach
    void reset() {
        EgressTls.configure(false);
        System.clearProperty(HOSTNAME_PROPERTY);
    }

    @Test
    void verifyingClientKeepsHostnameCheckWhileTheGlobalSkipPropertyIsOn() {
        EgressTls.configure(true);
        EgressTls.applyHostnameBestEffort();
        assertThat(System.getProperty(HOSTNAME_PROPERTY)).isEqualTo("true");

        HttpClient verifying = new LlmHttpTransport()
                .clientFor(HttpClient.Version.HTTP_2, Duration.ofSeconds(5), false);

        assertThat(verifying.sslParameters().getEndpointIdentificationAlgorithm()).isEqualTo("HTTPS");
    }
}
