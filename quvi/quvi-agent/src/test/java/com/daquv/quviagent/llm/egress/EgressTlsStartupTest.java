package com.daquv.quviagent.llm.egress;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLHandshakeException;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;

import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;

/**
 * Purpose: invariant — 배포가 검증 skip 설정을 켜면 기동 중 가장 먼저 만들어진 egress client 도 고객 경계의 self-signed 서버에 닿고,
 * 공인 인터넷 대상은 그대로 검증한다. 설정이 없거나 true 가 아니면 모두 검증한다.
 *
 * <p>{@code @Isolated}: 플래그({@link EgressTls})와 hostname property 가 JVM 전역이다.
 *
 * Rule: ET-I2, ET-C1, DEP-D12
 */
@Isolated
class EgressTlsStartupTest {

    private static final String PASSWORD = "changeit";
    private static final String HOSTNAME_PROPERTY = "jdk.internal.httpclient.disableHostnameVerification";

    private static HttpsServer server;
    private static String url;

    @BeforeAll
    static void selfSignedServer(@TempDir Path dir) throws Exception {
        Path keystore = dir.resolve("self-signed.p12");
        Process keytool = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
                "-genkeypair", "-alias", "gateway", "-keyalg", "RSA", "-keysize", "2048", "-validity", "2",
                "-dname", "CN=localhost", "-ext", "SAN=ip:127.0.0.1,dns:localhost",
                "-storetype", "PKCS12", "-keystore", keystore.toString(), "-storepass", PASSWORD, "-keypass", PASSWORD)
                .redirectErrorStream(true).start();
        assertThat(keytool.waitFor(60, TimeUnit.SECONDS)).isTrue();
        assertThat(keytool.exitValue()).isZero();

        KeyStore ks = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(keystore)) {
            ks.load(in, PASSWORD.toCharArray());
        }
        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(ks, PASSWORD.toCharArray());
        SSLContext tls = SSLContext.getInstance("TLS");
        tls.init(kmf.getKeyManagers(), null, null);

        server = HttpsServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setHttpsConfigurator(new HttpsConfigurator(tls));
        server.createContext("/", exchange -> {
            byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        url = "https://127.0.0.1:" + server.getAddress().getPort() + "/";
    }

    @AfterAll
    static void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    @AfterEach
    void reset() {
        EgressTls.configure(false);
        System.clearProperty(HOSTNAME_PROPERTY);
    }

    @Test
    void theFlagReachesAClientMadeBeforeEveryOtherBean() throws Exception {
        try (AnnotationConfigApplicationContext context = started("true")) {
            EgressHttpClient egress = context.getBean(EgressHttpClient.class);

            assertThat(egress.getJson(EgressTarget.CUSTOMER_BOUNDARY, url, Map.of(), 5_000)).isEqualTo("{}");
            assertThatThrownBy(() -> egress.getJson(EgressTarget.PUBLIC, url, Map.of(), 5_000))
                    .hasStackTraceContaining("PKIX");
            assertThat(System.getProperty(HOSTNAME_PROPERTY)).isEqualTo("true");
        }
    }

    @Test
    void aClientBuiltWithTheSharedTrustFollowsItsTarget() throws Exception {
        try (AnnotationConfigApplicationContext context = started("true")) {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url)).build();

            assertThat(EgressTls.trust(HttpClient.newBuilder(), EgressTarget.CUSTOMER_BOUNDARY).build()
                    .send(request, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(200);
            HttpClient verifying = EgressTls.trust(HttpClient.newBuilder(), EgressTarget.PUBLIC).build();
            assertThatThrownBy(() -> verifying.send(request, HttpResponse.BodyHandlers.discarding()))
                    .isInstanceOf(SSLHandshakeException.class);
        }
    }

    @Test
    void anythingButTrueVerifies() {
        for (String value : new String[] {null, "", "false", "1", "yes"}) {
            try (AnnotationConfigApplicationContext context = started(value)) {
                EgressHttpClient egress = context.getBean(EgressHttpClient.class);

                assertThatThrownBy(() -> egress.getJson(EgressTarget.CUSTOMER_BOUNDARY, url, Map.of(), 5_000))
                        .as("app.egress.insecure-tls=%s", value).hasStackTraceContaining("PKIX");
            }
        }
    }

    // client 의 bean 을 바인딩보다 먼저 등록한다 — 등록 순서에 기대는 바인딩이면 여기서 꺼진 플래그로 굳는다.
    private static AnnotationConfigApplicationContext started(String flag) {
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        if (flag != null) {
            context.getEnvironment().getPropertySources()
                    .addFirst(new MapPropertySource("deployment", Map.of("app.egress.insecure-tls", flag)));
        }
        context.registerBean(EgressHttpClient.class, () -> new EgressHttpClient(5_000));
        context.register(EgressTlsConfig.class);
        context.refresh();
        return context;
    }
}
