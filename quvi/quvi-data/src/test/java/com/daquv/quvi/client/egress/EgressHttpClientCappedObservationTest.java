package com.daquv.quvi.client.egress;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 응답 본문 상한이 걸린 호출(MCP server 로 가는 JSON-RPC 가 이 길로 간다)도 이중화 후보의 상태 판단을 고친다.
 * 502/503/504 와 서버에 닿지 못한 호출은 죽은 것으로, 성공한 호출은 살아 있는 것으로 표시한다.
 *
 * Rule: ET-I7
 */
class EgressHttpClientCappedObservationTest {

    private final EgressHttpClient egress = new EgressHttpClient(2_000L);

    @Test
    void aGatewayFailureMarksTheServerDead_andASuccessMarksItAliveAgain() throws Exception {
        AtomicInteger status = new AtomicInteger(503);
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        // 모든 경로에 같은 상태로 답한다 — 공유 EndpointHealth 의 백그라운드 점검이 /health 를 찔러 404(살아 있음)를 받으면
        // 503 으로 내린 표시를 확인 전에 되돌린다. 점검도 같은 답을 받으면 언제 끼어들어도 판정이 어긋나지 않는다.
        server.createContext("/", exchange -> {
            byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status.get(), body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            String primary = "http://127.0.0.1:" + server.getAddress().getPort() + "/mcp";
            EndpointHealth.shared().order(List.of(primary, "http://mcp-standby.invalid/mcp"));

            egress.postRawCapped(EgressTarget.CUSTOMER_BOUNDARY, primary, "{}", Map.of(), 5_000L, 4096);
            assertThat(EndpointHealth.shared().isUp(primary)).isFalse();

            status.set(200);
            egress.postRawCapped(EgressTarget.CUSTOMER_BOUNDARY, primary, "{}", Map.of(), 5_000L, 4096);
            assertThat(EndpointHealth.shared().isUp(primary)).isTrue();
        } finally {
            server.stop(0);
        }
    }

    @Test
    void aServerThatCannotBeReached_isMarkedDead() throws Exception {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }
        String down = "http://127.0.0.1:" + closedPort + "/mcp";
        EndpointHealth.shared().order(List.of(down, "http://mcp-standby.invalid/mcp"));

        assertThatThrownBy(() -> egress.postRawCapped(EgressTarget.CUSTOMER_BOUNDARY, down, "{}", Map.of(), 5_000L, 4096))
                .isInstanceOf(IOException.class);

        assertThat(EndpointHealth.shared().isUp(down)).isFalse();
    }
}
