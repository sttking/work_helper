package com.daquv.quvi.client.egress;

import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManagerFactory;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: boundary — 주소 고정 POST 는 이름을 다시 풀지 않고 받은 IP 로 붙되, 받는 쪽에는 URL 의 이름으로 보인다(SNI·인증서
 * 이름 확인·{@code Host}). 리다이렉트를 따라가지 않고, 본문은 상한까지만 읽으며, 답하지 않는 받는 쪽은 전체 한도에서 끊는다.
 */
class PinnedHttpsExchangeTest {

    private static final String PASSWORD = "changeit";
    // DNS 에 없는 이름 — 이 이름으로 닿는다면 다시 풀지 않고 받은 IP 로 붙었다는 뜻이다.
    private static final String HOST = "hook.test";
    // 전체 한도가 주제가 아닌 시험의 한도. 한도는 실제 시계라, 코어 수만큼의 클래스가 함께 도는 CI 에서 이 JVM 의 첫 TLS handshake 가
    // 5초를 넘으면 인증서 거절이 "한도 안에 끝나지 않음"으로 바뀌어 나온다. 한도 자체는 aReceiverThatDoesNotAnswer… 가 본다.
    private static final long NOT_MEASURED_MS = 600_000L;

    private static HttpsServer server;
    private static SSLSocketFactory trusting;
    private static int port;
    private static final Map<String, String> seen = new ConcurrentHashMap<>();

    @BeforeAll
    static void start(@TempDir Path dir) throws Exception {
        Path keystore = dir.resolve("hook.p12");
        Process keytool = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
                "-genkeypair", "-alias", "hook", "-keyalg", "RSA", "-keysize", "2048", "-validity", "2",
                "-dname", "CN=" + HOST, "-ext", "SAN=dns:" + HOST,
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
        SSLContext serverTls = SSLContext.getInstance("TLS");
        serverTls.init(kmf.getKeyManagers(), null, null);
        TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tmf.init(ks);
        SSLContext clientTls = SSLContext.getInstance("TLS");
        clientTls.init(null, tmf.getTrustManagers(), null);
        trusting = clientTls.getSocketFactory();

        server = HttpsServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setHttpsConfigurator(new HttpsConfigurator(serverTls));
        server.setExecutor(Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable, "pinned-test-server");
            thread.setDaemon(true);
            return thread;
        }));
        server.createContext("/hook", exchange -> {
            seen.put("host", exchange.getRequestHeaders().getFirst("Host"));
            seen.put("uri", exchange.getRequestURI().toString());
            seen.put("signature", String.valueOf(exchange.getRequestHeaders().getFirst("webhook-signature")));
            seen.put("body", new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] ok = "{\"challenge\":\"abc\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, 0);  // chunked
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(ok, 0, 5);
                out.flush();
                out.write(ok, 5, ok.length - 5);
            }
        });
        server.createContext("/huge", exchange -> {
            exchange.getRequestBody().readAllBytes();
            byte[] chunk = new byte[8192];
            Arrays.fill(chunk, (byte) 'x');
            exchange.sendResponseHeaders(200, chunk.length * 64L);
            try (OutputStream out = exchange.getResponseBody()) {
                for (int i = 0; i < 64; i++) out.write(chunk);
            } catch (IOException cut) {
                // 읽는 쪽이 상한에서 끊었다 — 기대한 일이다
            }
        });
        server.createContext("/moved", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.getResponseHeaders().add("Location", "https://" + HOST + ":" + port + "/hook");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.createContext("/silent", exchange -> {
            try {
                Thread.sleep(10_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        server.start();
        port = server.getAddress().getPort();
    }

    @AfterAll
    static void stop() {
        if (server != null) server.stop(0);
    }

    @Test
    void itReachesTheGivenAddressUnderTheUrlsName() throws Exception {
        HttpResponse<String> response = post("/hook?x=1", "{\"a\":1}", NOT_MEASURED_MS, 4096);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo("{\"challenge\":\"abc\"}");
        assertThat(seen).containsEntry("host", HOST + ":" + port).containsEntry("uri", "/hook?x=1")
                .containsEntry("signature", "v1,abc").containsEntry("body", "{\"a\":1}");
    }

    @Test
    void theCertificateIsCheckedAgainstTheUrlsNameNotTheAddress() {
        URI other = URI.create("https://other.test:" + port + "/hook");
        assertThatThrownBy(() -> PinnedHttpsExchange.post(trusting, other, List.of(InetAddress.getLoopbackAddress()),
                new byte[0], Map.of(), NOT_MEASURED_MS, 4096)).isInstanceOf(SSLException.class);
    }

    @Test
    void aRedirectIsReturnedNotFollowed() throws Exception {
        assertThat(post("/moved", "{}", NOT_MEASURED_MS, 4096).statusCode()).isEqualTo(302);
    }

    @Test
    void theBodyIsReadOnlyUpToTheCap() throws Exception {
        assertThat(post("/huge", "{}", NOT_MEASURED_MS, 4096).body()).hasSize(4096);
    }

    @Test
    void aReceiverThatDoesNotAnswerIsCutAtTheTotalLimit() {
        assertThatThrownBy(() -> post("/silent", "{}", 500L, 4096)).isInstanceOf(HttpTimeoutException.class);
    }

    private static HttpResponse<String> post(String path, String body, long timeoutMs, int max) throws IOException {
        return PinnedHttpsExchange.post(trusting, URI.create("https://" + HOST + ":" + port + path),
                List.of(InetAddress.getLoopbackAddress()), body.getBytes(StandardCharsets.UTF_8),
                Map.of("Content-Type", "application/json", "webhook-signature", "v1,abc"), timeoutMs, max);
    }
}
