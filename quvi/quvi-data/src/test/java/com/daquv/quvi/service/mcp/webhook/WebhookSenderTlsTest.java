package com.daquv.quvi.service.mcp.webhook;

import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.client.egress.EgressTarget;
import com.daquv.quvi.client.egress.EgressTls;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.mcp.McpServerVersionService;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Purpose: invariant — 검증 skip 플래그가 켜져도 등록된 Webhook 으로는 서버 인증서를 검증한 뒤에만 보낸다. 비밀 헤더가
 * 인증서를 확인하지 않은 상대에게 실리지 않는다. 같은 플래그로 내부망 endpoint 가는 길은 그대로 skip 한다.
 *
 * <p>{@code @Isolated}: 플래그({@link EgressTls})는 JVM 전역이고 Spring context 가 뜰 때마다 다시 싣는다.
 *
 * Rule: ET-I3
 */
@Isolated
class WebhookSenderTlsTest {

    private static final String PASSWORD = "changeit";
    private static final String HOSTNAME_PROPERTY = "jdk.internal.httpclient.disableHostnameVerification";

    private static final AtomicInteger hookHits = new AtomicInteger();
    private static HttpsServer server;
    private static String base;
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
            if (exchange.getRequestURI().getPath().equals("/hook")) hookHits.incrementAndGet();
            exchange.getRequestBody().readAllBytes();
            byte[] ok = "{}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, ok.length);
            exchange.getResponseBody().write(ok);
            exchange.close();
        });
        server.start();
        base = "https://127.0.0.1:" + server.getAddress().getPort();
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
    void withSkipOnARegisteredWebhookStillRefusesAnUnverifiedCertificate() throws Exception {
        EgressTls.configure(true);
        EgressHttpClient egress = new EgressHttpClient(5_000L);
        WebhookSender sender = new WebhookSender(mock(McpServerVersionService.class), mock(WebhookSecretStore.class),
                egress, mock(AuditLogService.class), 5_000L);

        // 같은 플래그로 내부망 endpoint 가는 길은 skip 한다 — 서버가 TLS 로는 닿는 곳임을 함께 보인다.
        assertThat(egress.postRaw(EgressTarget.CUSTOMER_BOUNDARY, base + "/probe", "{}", Map.of(), 5_000L)
                .statusCode()).isEqualTo(200);

        WebhookDefinition hook = new WebhookDefinition("alerts", "시험", base + "/hook",
                List.of(new WebhookDefinition.Header("Authorization", null, true)), "{\"text\": \"{{event.name}}\"}");
        WebhookSendResult result = sender.testDraft(hook, Map.of("authorization", "Bearer token1"), null);

        assertThat(result.ok()).isFalse();
        assertThat(result.status()).isNull();
        assertThat(result.error()).contains("SSL");
        assertThat(hookHits).hasValue(0);
    }
}
