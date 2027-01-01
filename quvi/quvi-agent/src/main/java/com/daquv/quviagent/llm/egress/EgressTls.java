package com.daquv.quviagent.llm.egress;

import java.net.http.HttpClient;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

import lombok.extern.slf4j.Slf4j;

/**
 * 단일 egress TLS 신뢰 정책 — quvi-data 의 모든 outbound HTTP 가 *하나의* trust 결정과 *하나의*
 * trust-all SSLContext 구현을 공유하는 수렴 지점.
 *
 * <p>고객사 사내 CA·self-signed 엔드포인트(SQL Proxy·LLM gateway/vLLM) 대응의 검증 skip 을 단일
 * 설정 키 <b>{@code app.egress.insecure-tls}</b> 로 결정한다(env {@code EGRESS_INSECURE_TLS} 는 그 yml 의
 * 입구일 뿐이다). quvi-side {@link EgressHttpClient} 와 {@code LlmHttpClient}(내부망 provider) 가 모두
 * 이 클래스를 통해 trust 를 결정/구성한다.
 *
 * <p><b>주의(java.net.http hostname 한계):</b> trust-all SSLContext 는 cert *체인* 검증만 끈다.
 * hostname 검증은 JVM 전역 시스템 프로퍼티 {@code jdk.internal.httpclient.disableHostnameVerification}
 * 로만 꺼지며 JDK 가 클래스 로드 시 1회 읽으므로 런타임 설정({@link #applyHostnameBestEffort()})은
 * best-effort 다. self-signed(보통 호스트명 불일치)까지 확실히 통과시키려면 배포 JVM 인자
 * {@code -Djdk.internal.httpclient.disableHostnameVerification=true} 가 필요하다.
 */
@Slf4j
public final class EgressTls {

    private static volatile boolean insecure;

    private EgressTls() {
    }

    /**
     * 기동 시 {@code EgressTlsConfig} 가 yml 값을 한 번 싣는다. 계약: 이 클래스는 env 를 직접 읽지 않는다 —
     * 설정 입구가 둘이면 WAR 처럼 env 를 못 주는 배포에서 한쪽 호출 경로만 풀린다.
     */
    public static void configure(boolean insecureTls) {
        insecure = insecureTls;
    }

    /**
     * outbound TLS 검증 skip 여부 — 단일 source of truth. LLM 클라이언트(비-Spring 정적 컨텍스트)와
     * quvi Spring bean 이 모두 이 메서드를 호출해 같은 결정을 공유한다. {@link #configure} 전에는 false(검증).
     */
    public static boolean insecureEnabled() {
        return insecure;
    }

    /** ET-I3: 이 호출이 검증 skip 을 받는가. 플래그가 켜져 있어도 {@link EgressTarget#PUBLIC} 은 받지 않는다. */
    public static boolean skips(EgressTarget target) {
        return insecure && target == EgressTarget.CUSTOMER_BOUNDARY;
    }

    /**
     * 검증하는 client 에 줄 SSL 파라미터. 함정: skip 이 켜지면 hostname 검증을 끄는 JVM 전역 property 도 켜진다.
     * java.net.http 는 client 가 미리 정한 endpoint identification 을 그 property 로 덮지 않는다 — 이 값을 빼면
     * 체인만 보고 이름은 보지 않는다. 검증하는 모든 client 가 이것을 쓴다.
     */
    public static SSLParameters verifyingParameters() {
        SSLParameters parameters;
        try {
            parameters = SSLContext.getDefault().getDefaultSSLParameters();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("default SSLContext unavailable", e);
        }
        parameters.setEndpointIdentificationAlgorithm("HTTPS");
        return parameters;
    }

    /** 이 대상으로 가는 client 의 신뢰를 정한다 — {@link #skips} 면 검증 skip, 아니면 체인과 이름을 모두 검증한다. */
    public static HttpClient.Builder trust(HttpClient.Builder builder, EgressTarget target) {
        return skips(target) ? builder.sslContext(trustAllContext()) : builder.sslParameters(verifyingParameters());
    }

    /**
     * insecure 시 hostname 검증을 best-effort 로 비활성화(JVM 전역 프로퍼티 설정 + 경고).
     * 확실한 비활성화는 배포 JVM 인자 권장(클래스 javadoc 참고).
     */
    public static void applyHostnameBestEffort() {
        System.setProperty("jdk.internal.httpclient.disableHostnameVerification", "true");
        log.warn("egress TLS 검증 비활성화(app.egress.insecure-tls=true) — 고객사 사내 CA/self-signed 내부망 전용, "
                + "신뢰된 망에서만. hostname 검증 확실 비활성화는 JVM 인자 "
                + "-Djdk.internal.httpclient.disableHostnameVerification=true 필요.");
    }

    /** 모든 서버 인증서를 통과시키는 SSLContext. cert 체인 검증만 끈다(hostname 은 별도, 위 참고). */
    public static SSLContext trustAllContext() {
        try {
            TrustManager[] trustAll = new TrustManager[] {
                    new X509TrustManager() {
                        @Override
                        public void checkClientTrusted(X509Certificate[] chain, String authType) { }
                        @Override
                        public void checkServerTrusted(X509Certificate[] chain, String authType) { }
                        @Override
                        public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
                    }
            };
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(null, trustAll, new SecureRandom());
            return ctx;
        } catch (Exception e) {
            throw new IllegalStateException("Failed to build trust-all SSLContext for egress insecure TLS", e);
        }
    }
}
