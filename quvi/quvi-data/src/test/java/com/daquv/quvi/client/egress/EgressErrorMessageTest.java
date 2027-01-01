package com.daquv.quvi.client.egress;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/**
 * Purpose: boundary — egress 호출이 실패해 던지는 예외의 메시지에는 주소의 query string·user-info 가 없고 받는 쪽 본문은 앞부분만
 * 든다. 호출자가 그 메시지를 그대로 log·API 응답에 싣기 때문이다. 전체 본문은 {@link EgressHttpException#body()} 로만 나온다.
 */
class EgressErrorMessageTest {

    private static final String SECRET = "s3cr3t-token";
    private static final String LONG_BODY = "{\"error\":\"server_error\",\"detail\":\"" + "x".repeat(2_000) + "\"}";

    private static HttpServer server;
    private static String base;

    @BeforeAll
    static void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/fail", exchange -> {
            byte[] body = LONG_BODY.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(500, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/drip", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                for (int i = 0; i < 50; i++) {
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
    void aNon2xxMessageDropsTheQueryAndCutsTheBodyButTheBodyFieldKeepsItWhole() {
        EgressHttpException e = catchThrowableOfType(
                () -> egress.getJson(EgressTarget.PUBLIC, base + "/fail?access_token=" + SECRET, Map.of(), 5_000L),
                EgressHttpException.class);

        assertThat(e.statusCode()).isEqualTo(500);
        assertThat(e.getMessage())
                .contains("HTTP 500 from " + base + "/fail")
                .doesNotContain(SECRET)
                .doesNotContain("access_token")
                .hasSizeLessThan(500);
        assertThat(e.body()).isEqualTo(LONG_BODY);
    }

    @Test
    void aTimeoutMessageDropsTheQuery() {
        HttpTimeoutException e = catchThrowableOfType(
                () -> egress.postRawCapped(EgressTarget.PUBLIC, base + "/drip?token=" + SECRET, "{}", Map.of(), 500L, 4096),
                HttpTimeoutException.class);

        assertThat(e.getMessage()).contains(base + "/drip").doesNotContain(SECRET);
    }

    @Test
    void anAddressThatIsNotAUriIsRefusedWithoutQuotingIt() {
        // 2026-12-13: 잘못된 문자가 든 주소의 거절 문구가 query 의 key 를 실어 ERROR 줄에 남았다(#10186).
        IllegalArgumentException e = catchThrowableOfType(() -> egress.sendBytes(EgressTarget.PUBLIC, "GET",
                        base + "/items?serviceKey=" + SECRET + "&q=a b|c", null, Map.of(), 1_000L),
                IllegalArgumentException.class);

        assertThat(e).isNotNull();
        assertThat(e.getMessage()).contains("invalid URL").doesNotContain(SECRET).doesNotContain("serviceKey");
        assertThat(e.getCause()).isNull();
    }

    @Test
    void theShownAddressKeepsSchemeHostPortAndPathOnly() {
        assertThat(EgressHttpClient.shown("https://user:" + SECRET + "@auth.example.com:8443/oauth/token?key=" + SECRET + "#frag"))
                .isEqualTo("https://auth.example.com:8443/oauth/token");
        assertThat(EgressHttpClient.shown("http://auth.example.com")).isEqualTo("http://auth.example.com");
    }
}
