package com.daquv.quvi.client.egress;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: property — 받는 쪽을 믿을 수 없는 호출은 응답 본문을 상한까지만 받고, 본문을 흘려 붙잡아도 전체 한도 안에 끝난다.
 */
@Isolated
class EgressHttpClientCappedTest {

    private static HttpServer server;
    private static String base;

    @BeforeAll
    static void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/small", exchange -> {
            byte[] body = "{\"challenge\":\"abc\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/huge", exchange -> {
            byte[] chunk = new byte[8192];
            Arrays.fill(chunk, (byte) 'x');
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                for (int i = 0; i < 1024; i++) out.write(chunk);
            } catch (IOException cut) {
                // 읽는 쪽이 상한에서 끊었다 — 기대한 일이다
            }
        });
        server.createContext("/missing", exchange -> {
            byte[] body = "gone".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(404, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/drip", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                for (int i = 0; i < 100; i++) {
                    out.write('x');
                    out.flush();
                    Thread.sleep(100);
                }
            } catch (IOException | InterruptedException cut) {
                // 읽는 쪽이 한도에서 끊었다 — 기대한 일이다
            }
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterAll
    static void stop() {
        if (server != null) server.stop(0);
    }

    private final EgressHttpClient egress = new EgressHttpClient(5_000L);

    @Test
    void aBodyWithinTheCapComesBackWhole() throws Exception {
        HttpResponse<String> response = egress.postRawCapped(EgressTarget.PUBLIC, base + "/small", "{}", Map.of(), 5_000L, 4096);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo("{\"challenge\":\"abc\"}");
    }

    @Test
    void aBodyOverTheCapIsCutAtTheCap() throws Exception {
        HttpResponse<String> response = egress.postRawCapped(EgressTarget.PUBLIC, base + "/huge", "{}", Map.of(), 5_000L, 4096);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).hasSize(4096);
    }

    @Test
    void aGetBodyOverTheCapIsCutAtTheCap() throws Exception {
        assertThat(egress.getJsonCapped(EgressTarget.PUBLIC, base + "/small", Map.of(), 5_000L, 4096))
                .isEqualTo("{\"challenge\":\"abc\"}");
        assertThat(egress.getJsonCapped(EgressTarget.PUBLIC, base + "/huge", Map.of(), 5_000L, 4096)).hasSize(4096);
    }

    @Test
    void aCappedGetThatIsNot2xxThrowsWithItsStatus() {
        assertThatThrownBy(() -> egress.getJsonCapped(EgressTarget.PUBLIC, base + "/missing", Map.of(), 5_000L, 4096))
                .isInstanceOfSatisfying(EgressHttpException.class, e -> assertThat(e.statusCode()).isEqualTo(404));
    }

    @Test
    void aBodyDrippedPastTheTotalLimitTimesOut() {
        long started = System.nanoTime();

        assertThatThrownBy(() -> egress.postRawCapped(EgressTarget.PUBLIC, base + "/drip", "{}", Map.of(), 1_000L, 4096))
                .isInstanceOf(HttpTimeoutException.class);
        assertThat((System.nanoTime() - started) / 1_000_000L).isLessThan(4_000L);
    }
}
