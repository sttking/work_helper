package com.daquv.quviagent.runtime.tool.websearch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.llm.auth.RequestSigner;
import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;

/**
 * Purpose: invariant — 검색 서버가 인증서 검증 거절처럼 언어모델 실패로 분류되지 않는 전송 실패로 닿지 못해도, 검색은 내부 오류가
 * 아니라 이유를 단 검색 실패({@link WebSearchBackend.WebSearchException})로 끝난다.
 *
 * Rule: WS-I5
 */
class HttpSearchBackendTransportFailureTest {

    private static final String PASSWORD = "changeit";
    private static final AtomicInteger hits = new AtomicInteger();
    private static HttpsServer server;
    private static String base;

    @BeforeAll
    static void selfSignedServer(@TempDir Path dir) throws Exception {
        Path keystore = dir.resolve("self-signed.p12");
        Process keytool = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
                "-genkeypair", "-alias", "search", "-keyalg", "RSA", "-keysize", "2048", "-validity", "2",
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
            hits.incrementAndGet();
            exchange.getRequestBody().readAllBytes();
            byte[] ok = "{}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, ok.length);
            exchange.getResponseBody().write(ok);
            exchange.close();
        });
        server.start();
        base = "https://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterAll
    static void stop() {
        if (server != null) server.stop(0);
    }

    @Test
    void aSearchServerWhoseCertificateIsRefusedFailsTheSearchWithItsReason() {
        WebSearchBackend.Connection connection =
                new WebSearchBackend.Connection(base, base, "k", Map.of(), RequestSigner.NONE, false, 0);

        assertThatThrownBy(() -> new ClaudeWebSearchBackend(connection, new LlmHttpTransport(), "m").search("q"))
                .isInstanceOf(WebSearchBackend.WebSearchException.class)
                .hasMessageContaining("failed");
        assertThat(hits).hasValue(0);
    }
}
