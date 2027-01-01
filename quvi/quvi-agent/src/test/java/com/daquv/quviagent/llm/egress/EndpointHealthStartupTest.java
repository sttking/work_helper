package com.daquv.quviagent.llm.egress;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;

import com.sun.net.httpserver.HttpServer;

/**
 * Purpose: invariant — 배포가 health 경로의 200 을 요구하면(strict) 그 경로에 200 이 아닌 답을 하는 서버는 5xx 가 아니어도 후순위가 되고,
 * 설정이 없으면 5xx 가 아닌 답을 하는 서버는 산 것으로 본다. 본문을 끝내지 않는 서버도 점검을 붙잡지 못한다.
 *
 * <p>{@code @Isolated}: 점검 설정({@link EndpointHealth#shared()})이 JVM 전역이다.
 *
 * Rule: ET-I7, ET-C4
 */
@Isolated
class EndpointHealthStartupTest {

    private HttpServer notReady;
    private HttpServer ready;

    @BeforeEach
    void servers() throws IOException {
        notReady = answering(429);
        ready = answering(200);
    }

    @AfterEach
    void reset() {
        notReady.stop(0);
        ready.stop(0);
        EndpointHealth.configure(EndpointHealth.Settings.DEFAULT, null);
    }

    @Test
    void strictModeAsksTheConfiguredPathFor200() {
        assertThat(chosenAfterAProbe(Map.of("app.egress.failover.probe-mode", "strict",
                "app.egress.failover.probe-path", "ready"))).isEqualTo(urlOf(ready));
    }

    @Test
    void withoutSettingsAnyAnswerBelow500IsAlive() {
        assertThat(chosenAfterAProbe(Map.of())).isEqualTo(urlOf(notReady));
    }

    @Test
    void aServerThatNeverFinishesItsBodyIsAliveAndDoesNotHoldTheProbe() throws IOException {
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
        try {
            // 한도는 빠르기가 아니라 멈춤을 가른다 — 본문을 기다리면 점검이 끝나지 않는다.
            assertThat(assertTimeoutPreemptively(Duration.ofSeconds(60), () -> EndpointHealth.probeOverNetwork(
                    urlOf(stalled), EgressTarget.PUBLIC, EndpointHealth.Settings.DEFAULT))).isTrue();
        } finally {
            release.countDown();
            stalled.stop(0);
        }
    }

    private String chosenAfterAProbe(Map<String, Object> deployment) {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("deployment", deployment));
            context.register(EndpointHealthConfig.class);
            context.refresh();

            List<String> candidates = List.of(urlOf(notReady), urlOf(ready));
            EndpointHealth.shared().resolve(candidates);
            EndpointHealth.shared().probeAll();
            return EndpointHealth.shared().resolve(candidates);
        }
    }

    // /ready 에만 status 로 답하고 그 밖의 경로는 200 이다 — 점검이 정한 경로를 묻지 않으면 strict 여도 산 것으로 보인다.
    private static HttpServer answering(int status) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            exchange.sendResponseHeaders("/ready".equals(exchange.getRequestURI().getPath()) ? status : 200, -1);
            exchange.close();
        });
        server.start();
        return server;
    }

    private static String urlOf(HttpServer server) {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }
}
