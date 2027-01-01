package com.daquv.quvi.client.egress;

import java.io.IOException;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.UnaryOperator;

import com.daquv.quvi.client.egress.EndpointHealth.ProbeMode;
import com.daquv.quvi.client.egress.EndpointHealth.Settings;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * Purpose: invariant — 이중화 후보가 여럿인 주소만 상태를 가지며, 호출은 살아 있다고 판단한 첫 후보로 가고, 모두 죽었다고
 * 판단해도 호출을 막지 않는다. 점검은 5xx·무응답만 죽은 것으로 보고(health 경로가 없는 서버도 산다), 본문을 끝내지 않는 서버 하나가 회차를
 * 붙잡지 못한다.
 *
 * Rule: ET-I6, ET-I7, ET-C4
 */
class EndpointHealthTest {

    private static final String A = "http://a.example:8080";
    private static final String B = "http://b.example:8080";

    private final AtomicLong now = new AtomicLong(1_000);

    private EndpointHealth health(Map<String, Boolean> alive) {
        return new EndpointHealth(Settings.DEFAULT, (origin, target, settings) -> alive.getOrDefault(origin, false),
                now::get, false);
    }

    @Test
    void singleCandidate_isNeverRegistered() {
        EndpointHealth health = health(Map.of());

        assertThat(health.resolve(List.of(A))).isEqualTo(A);
        health.reportFailure(A);

        assertThat(health.snapshot()).isEmpty();
        assertThat(health.resolve(List.of(A))).isEqualTo(A);
    }

    @Test
    void resolve_prefersFirstCandidate_andMovesToNextWhenItFails() {
        EndpointHealth health = health(Map.of());
        List<String> candidates = List.of(A + "/v1", B + "/v1");

        assertThat(health.resolve(candidates)).isEqualTo(A + "/v1");
        health.reportFailure(A + "/v1/chat");

        assertThat(health.resolve(candidates)).isEqualTo(B + "/v1");
    }

    @Test
    void whenEveryCandidateIsDown_theFirstIsStillTried() {
        EndpointHealth health = health(Map.of());
        List<String> candidates = List.of(A, B);
        health.resolve(candidates);
        health.reportFailure(A);
        health.reportFailure(B);

        assertThat(health.resolve(candidates)).isEqualTo(A);
    }

    @Test
    void probe_marksDownAndRestores() {
        Map<String, Boolean> alive = new ConcurrentHashMap<>(Map.of(
                "http://a.example:8080", false, "http://b.example:8080", true));
        EndpointHealth health = health(alive);
        List<String> candidates = List.of(A, B);
        health.resolve(candidates);

        health.probeAll();
        assertThat(health.resolve(candidates)).isEqualTo(B);

        alive.put("http://a.example:8080", true);
        health.probeAll();
        assertThat(health.resolve(candidates)).isEqualTo(A);
    }

    @Test
    void observeStatus_gatewayFailuresExcludeAndSuccessRestores_otherStatusesDoNot() {
        EndpointHealth health = health(Map.of());
        List<String> candidates = List.of(A, B);
        health.resolve(candidates);

        health.observeStatus(A + "/x", 404);
        health.observeStatus(A + "/x", 500);
        assertThat(health.resolve(candidates)).isEqualTo(A);

        health.observeStatus(A + "/x", 503);
        assertThat(health.resolve(candidates)).isEqualTo(B);

        health.observeStatus(A + "/x", 200);
        assertThat(health.resolve(candidates)).isEqualTo(A);
    }

    @Test
    void observeFailure_readTimeoutIsNotAReason_connectionRefusedIs() {
        EndpointHealth health = health(Map.of());
        List<String> candidates = List.of(A, B);
        health.resolve(candidates);

        health.observeFailure(A, new HttpTimeoutException("request timed out"));
        assertThat(health.resolve(candidates)).isEqualTo(A);

        health.observeFailure(A, new IOException("wrapped", new ConnectException("refused")));
        assertThat(health.resolve(candidates)).isEqualTo(B);
    }

    @Test
    void unusedOrigins_areDroppedFromProbing() {
        EndpointHealth health = health(Map.of());
        health.resolve(List.of(A, B));

        now.addAndGet(2 * 60 * 60 * 1000L);
        health.probeAll();

        assertThat(health.snapshot()).isEmpty();
    }

    @Test
    void parse_splitsOnCommaAndWhitespace_andKeepsOrder() {
        assertThat(EndpointCandidates.parse(" http://a:1 ,http://b:2\nhttp://c:3 "))
                .containsExactly("http://a:1", "http://b:2", "http://c:3");
        assertThat(EndpointCandidates.parse("http://a:1")).containsExactly("http://a:1");
        assertThat(EndpointCandidates.parse(null)).isEmpty();
    }

    @Test
    void originOf_ignoresPath_andFillsDefaultPort() {
        assertThat(EndpointCandidates.originOf("https://Host.example/v1/chat?x=1")).isEqualTo("https://host.example:443");
        assertThat(EndpointCandidates.originOf("http://host.example/v1")).isEqualTo("http://host.example:80");
        assertThat(EndpointCandidates.originOf("not a url")).isNull();
    }

    @Test
    void httpProbe_countsAnyNon5xxAnswerAsAlive_becauseManyServersHaveNoHealthPath() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/health", exchange -> {
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.createContext("/degraded/health", exchange -> {
            exchange.sendResponseHeaders(503, -1);
            exchange.close();
        });
        server.createContext("/needs-auth", exchange -> {
            exchange.sendResponseHeaders(401, -1);
            exchange.close();
        });
        server.start();
        try {
            String origin = "http://127.0.0.1:" + server.getAddress().getPort();

            assertThat(EndpointHealth.probeOverNetwork(origin, EgressTarget.PUBLIC, Settings.DEFAULT)).isTrue();
            assertThat(EndpointHealth.probeOverNetwork(origin, EgressTarget.PUBLIC,
                    new Settings(10_000, 2_000, "/degraded/health", ProbeMode.HTTP))).isFalse();
            // 모르는 경로(404)·인증 요구(401)는 서버가 답한다는 뜻이다
            assertThat(EndpointHealth.probeOverNetwork(origin, EgressTarget.PUBLIC,
                    new Settings(10_000, 2_000, "/missing", ProbeMode.HTTP))).isTrue();
            assertThat(EndpointHealth.probeOverNetwork(origin, EgressTarget.PUBLIC,
                    new Settings(10_000, 2_000, "/needs-auth", ProbeMode.HTTP))).isTrue();
        } finally {
            server.stop(0);
        }
    }

    @Test
    void serverThatNeverFinishesItsBody_isAlive_andDoesNotHoldUpTheRound() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        HttpServer stalled = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        stalled.createContext("/", exchange -> {
            exchange.sendResponseHeaders(200, 10);
            exchange.getResponseBody().flush();
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        stalled.start();
        try (ServerSocket open = new ServerSocket(0)) {
            String origin = "http://127.0.0.1:" + stalled.getAddress().getPort();
            String other = EndpointHealth.TCP_SCHEME + "127.0.0.1:" + open.getLocalPort();
            EndpointHealth health = new EndpointHealth(Settings.DEFAULT, EndpointHealth::probeOverNetwork, now::get, false);
            health.resolve(List.of(origin, other));
            health.reportFailure(origin);
            health.reportFailure(other);

            // 한도는 빠르기가 아니라 멈춤을 가른다 — 본문을 기다리면 회차가 끝나지 않는다.
            assertTimeoutPreemptively(Duration.ofSeconds(60), health::probeAll);

            assertThat(health.isUp(origin)).isTrue();
            assertThat(health.isUp(other)).isTrue();
        } finally {
            release.countDown();
            stalled.stop(0);
        }
    }

    @Test
    void strictProbe_treatsOnly200AsAlive() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/health", exchange -> {
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.start();
        try {
            String origin = "http://127.0.0.1:" + server.getAddress().getPort();

            assertThat(EndpointHealth.probeOverNetwork(origin, EgressTarget.PUBLIC,
                    new Settings(10_000, 2_000, "/health", ProbeMode.STRICT))).isTrue();
            assertThat(EndpointHealth.probeOverNetwork(origin, EgressTarget.PUBLIC,
                    new Settings(10_000, 2_000, "/missing", ProbeMode.STRICT))).isFalse();
        } finally {
            server.stop(0);
        }
    }

    @Test
    void probe_failsFastWhenNothingListens_andTcpModeOnlyNeedsTheSocket() throws Exception {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }
        String closed = "http://127.0.0.1:" + closedPort;
        assertThat(EndpointHealth.probeOverNetwork(closed, EgressTarget.PUBLIC, Settings.DEFAULT)).isFalse();
        assertThat(EndpointHealth.probeOverNetwork(closed, EgressTarget.PUBLIC,
                new Settings(10_000, 2_000, "/health", ProbeMode.TCP))).isFalse();

        try (ServerSocket open = new ServerSocket(0)) {
            String origin = "http://127.0.0.1:" + open.getLocalPort();
            assertThat(EndpointHealth.probeOverNetwork(origin, EgressTarget.PUBLIC,
                    new Settings(10_000, 2_000, "/health", ProbeMode.TCP))).isTrue();
        }
    }

    @Test
    void order_putsAliveFirstThenDead_keepingTheWrittenOrderInEachGroup() {
        EndpointHealth health = health(Map.of());
        String c = "http://c.example:8080";
        health.order(List.of(A, B, c));
        health.reportFailure(A);

        assertThat(health.order(List.of(A, B, c))).containsExactly(B, c, A);
        assertThat(health.isUp(A)).isFalse();
        assertThat(health.isUp(B)).isTrue();
        assertThat(health.isUp("http://never-registered.example:1")).isTrue();
    }

    @Test
    void call_movesToTheNextCandidate_onlyWhenTheServerWasNotReached() throws Exception {
        EndpointHealth health = health(Map.of());
        List<String> candidates = List.of(A, B);
        List<String> tried = new ArrayList<>();

        String body = health.call(candidates, EgressTarget.CUSTOMER_BOUNDARY, url -> {
            tried.add(url);
            if (url.equals(A)) {
                throw new IOException("refused", new ConnectException("refused"));
            }
            return "ok from " + url;
        });

        assertThat(body).isEqualTo("ok from " + B);
        assertThat(tried).containsExactly(A, B);
        assertThat(health.isUp(A)).isFalse();

        // 서버에 닿은 뒤의 실패(읽기 시간 초과 등)는 다시 보내지 않는다 — 같은 호출이 두 번 실행될 수 있다.
        assertThatThrownBy(() -> health.call(List.of(B, A), EgressTarget.CUSTOMER_BOUNDARY, url -> {
            throw new HttpTimeoutException("request timed out");
        })).isInstanceOf(HttpTimeoutException.class);
    }

    @Test
    void alternativesOf_keepsThePathAndUsesOnlyTheGivenList_matchingAWholeAddress() {
        EndpointHealth health = health(Map.of());
        String c = "http://c.example:8080";

        assertThat(health.alternativesOf(List.of(A + "/v1", B + "/v1", c + "/v1"), A + "/v1/chat/completions"))
                .containsExactly(B + "/v1/chat/completions", c + "/v1/chat/completions");
        // 포트·호스트·경로가 접두사로만 겹치는 주소는 그 후보의 것이 아니다
        assertThat(health.alternativesOf(List.of("http://a.example:80", B), A + "/v1")).isEmpty();
        assertThat(health.alternativesOf(List.of("http://a.exam", B), A + "/v1")).isEmpty();
        assertThat(health.alternativesOf(List.of(A + "/v", B + "/v"), A + "/v1/chat")).isEmpty();
        assertThat(health.alternativesOf(List.of(A), A + "/v1")).isEmpty();
    }

    @Test
    void alternativesOf_withUrlModes_appliesTheSameModeToEachCandidate_whateverFormItWasWrittenIn() {
        EndpointHealth health = health(Map.of());
        String c = "http://c.example:8080";
        UnaryOperator<String> chat = u -> (u.endsWith("/v1") ? u : u + "/v1") + "/chat/completions";
        UnaryOperator<String> models = u -> (u.endsWith("/v1") ? u : u + "/v1") + "/models";

        // 첫 후보 뒤의 경로(/chat/completions)를 bare host 후보에 이어 붙이면 /v1 이 빠진다
        assertThat(health.alternativesOf(List.of(A + "/v1", B + "/v1", c), A + "/v1/chat/completions",
                List.of(models, chat)))
                .containsExactly(B + "/v1/chat/completions", c + "/v1/chat/completions");
        assertThat(health.alternativesOf(List.of(A, c + "/v1"), A + "/v1/models?limit=10", List.of(chat, models)))
                .containsExactly(c + "/v1/models?limit=10");
        // 어느 규칙으로도 만들지 않은 주소는 경로를 이어 붙인다
        assertThat(health.alternativesOf(List.of(A, B), A + "/tokenize", List.of(chat, models)))
                .containsExactly(B + "/tokenize");
    }

    @Test
    void call_withOneCandidate_runsOnceAndPropagates() {
        EndpointHealth health = health(Map.of());

        assertThatThrownBy(() -> health.call(List.of(A), EgressTarget.CUSTOMER_BOUNDARY, url -> {
            throw new IOException("refused", new ConnectException("refused"));
        })).isInstanceOf(IOException.class);
        assertThat(health.snapshot()).isEmpty();
    }

    @Test
    void tcpCandidate_isProbedByConnecting_whateverTheGlobalModeIs() throws Exception {
        try (ServerSocket open = new ServerSocket(0)) {
            assertThat(EndpointHealth.probeOverNetwork(
                    EndpointHealth.TCP_SCHEME + "127.0.0.1:" + open.getLocalPort(), EgressTarget.PUBLIC, Settings.DEFAULT)).isTrue();
        }
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }
        assertThat(EndpointHealth.probeOverNetwork(
                EndpointHealth.TCP_SCHEME + "127.0.0.1:" + closedPort, EgressTarget.PUBLIC, Settings.DEFAULT)).isFalse();
    }
}
