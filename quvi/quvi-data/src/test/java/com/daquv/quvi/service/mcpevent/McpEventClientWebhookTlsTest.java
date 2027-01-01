package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.client.egress.EgressTarget;
import com.daquv.quvi.client.egress.EgressTls;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 검증 skip 플래그가 켜져도 client 가 준 event webhook 주소로는 서버 인증서를 검증한 뒤에만 보낸다. 같은
 * 플래그로 내부망 endpoint 가는 길은 그대로 skip 한다.
 *
 * <p>{@code @Isolated}: 플래그({@link EgressTls})는 JVM 전역이고 Spring context 가 뜰 때마다 다시 싣는다.
 *
 * Rule: ET-I3
 */
@Isolated
class McpEventClientWebhookTlsTest {

    private static final String PASSWORD = "changeit";
    private static final String HOSTNAME_PROPERTY = "jdk.internal.httpclient.disableHostnameVerification";

    private static HttpsServer server;
    private static String url;
    private static String hostnameBefore;

    @BeforeAll
    static void selfSignedServer(@TempDir Path dir) throws Exception {
        Path keystore = dir.resolve("self-signed.p12");
        Process keytool = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
                "-genkeypair", "-alias", "hook", "-keyalg", "RSA", "-keysize", "2048", "-validity", "2",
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
            byte[] ok = "{}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, ok.length);
            exchange.getResponseBody().write(ok);
            exchange.close();
        });
        server.start();
        url = "https://127.0.0.1:" + server.getAddress().getPort() + "/hook";
        hostnameBefore = System.getProperty(HOSTNAME_PROPERTY);
    }

    @AfterAll
    static void stop() {
        if (server != null) server.stop(0);
        EgressTls.configure(false);
        if (hostnameBefore == null) System.clearProperty(HOSTNAME_PROPERTY);
        else System.setProperty(HOSTNAME_PROPERTY, hostnameBefore);
    }

    @Test
    void withSkipOnTheClientWebhookStillRefusesAnUnverifiedCertificate() throws Exception {
        EgressTls.configure(true);
        EgressHttpClient egress = new EgressHttpClient(5_000L);
        // 사설 주소를 허용해야 127.0.0.1 의 self-signed 서버에 닿는다 — 주소 확인이 아니라 TLS 에서 막히는지를 본다.
        McpEventClientWebhook webhook = new McpEventClientWebhook(egress, null, true);

        // 같은 플래그로 내부망 endpoint 가는 길은 skip 한다 — 서버가 TLS 로는 닿는 곳임을 함께 보인다.
        assertThat(egress.postRaw(EgressTarget.CUSTOMER_BOUNDARY, url, "{}", Map.of(), 5_000L).statusCode()).isEqualTo(200);

        String secret = "whsec_" + Base64.getEncoder().encodeToString(new byte[32]);
        assertThat(webhook.verify(url, secret, "sub-1")).isEqualTo("tls_error");

        // 막는 쪽은 호출이 고른 대상 종류다 — 같은 client 로 PUBLIC 을 고르면 어느 호출이든 검증한다.
        assertThatThrownBy(() -> egress.postRaw(EgressTarget.PUBLIC, url, "{}", Map.of(), 5_000L))
                .isInstanceOf(IOException.class);
    }
}
