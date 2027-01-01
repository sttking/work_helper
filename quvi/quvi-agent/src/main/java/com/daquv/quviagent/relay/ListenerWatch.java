package com.daquv.quviagent.relay;

import java.net.HttpURLConnection;
import java.net.URI;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.apache.catalina.LifecycleState;
import org.apache.catalina.connector.Connector;
import org.apache.coyote.AbstractProtocol;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.boot.web.context.WebServerInitializedEvent;
import org.springframework.boot.web.embedded.tomcat.TomcatWebServer;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import lombok.extern.slf4j.Slf4j;

/**
 * 이 서버의 listener 마다 정말 답하는지 스스로 물어 본다. 힙이 모자라 Tomcat 의 Poller 스레드가 죽으면 포트는 연결을 받기만 하고 답하지 않고,
 * Tomcat 은 그 스레드를 다시 세우지 않는다 — 릴레이의 포트가 그렇게 되면 화면은 멀쩡한데 도는 대화의 도구 호출이 모두 멈춘다.
 *
 * <p>답하지 않으면 {@code /health/ready} 를 DOWN 으로 하고, 스레드가 죽어서면 그 listener 만 닫았다 다시 연다. 프로세스를 끝내지 않는다 —
 * 도는 턴은 그대로다. 스레드가 살아 있으면 느린 것이므로 열린 호출을 끊지 않게 두고 알리기만 한다.
 */
@Slf4j
@Component("listeners")
class ListenerWatch implements HealthIndicator, DisposableBean {

    private static final long EVERY_MS = 10_000;
    private static final int ANSWER_MS = 5_000;
    // 긴 GC 하나로 준비 상태가 흔들리지 않게.
    private static final int MISSES = 2;

    private final Set<Integer> silent = ConcurrentHashMap.newKeySet();
    private volatile Thread watcher;

    @EventListener
    void started(WebServerInitializedEvent event) {
        if (watcher == null && event.getWebServer() instanceof TomcatWebServer server) {
            Thread thread = new Thread(() -> watch(server), "listener-watch");
            thread.setDaemon(true);
            watcher = thread;
            thread.start();
        }
    }

    @Override
    public Health health() {
        return silent.isEmpty() ? Health.up().build() : Health.down().withDetail("silent", Set.copyOf(silent)).build();
    }

    @Override
    public void destroy() {
        Thread thread = watcher;
        if (thread != null) {
            thread.interrupt();
        }
    }

    private void watch(TomcatWebServer server) {
        Map<Integer, Integer> misses = new HashMap<>();
        while (true) {
            // 힙이 모자란 바로 그때 도는 스레드라 Error 에도 죽지 않는다.
            try {
                Thread.sleep(EVERY_MS);
                look(List.of(server.getTomcat().getService().findConnectors()), misses);
            } catch (InterruptedException e) {
                return;
            } catch (Throwable e) {
                complain(e);
            }
        }
    }

    private static void complain(Throwable e) {
        try {
            log.error("[listener] the watch over the listeners failed once and goes on", e);
        } catch (Throwable ignored) {
            // 적을 힙도 없다 — 다음 번에 다시 본다.
        }
    }

    void look(List<Connector> connectors, Map<Integer, Integer> misses) throws Exception {
        for (Connector connector : connectors) {
            // 다시 열다 실패한 listener 는 잡은 포트가 없다 — 정해 둔 포트로 다시 연다. 종료하며 닫은 포트는 FAILED 가 아니라 건너뛴다.
            int port = connector.getState() == LifecycleState.FAILED ? connector.getPort() : connector.getLocalPort();
            if (port <= 0) {
                continue;
            }
            if (answers(port)) {
                misses.remove(port);
                if (silent.remove(port)) {
                    log.info("[listener] port {} answers again", port);
                }
                continue;
            }
            if (misses.merge(port, 1, Integer::sum) < MISSES) {
                continue;
            }
            Set<String> dead = deadThreads(connector);
            if (silent.add(port)) {
                log.error("[listener] LISTENER SILENT port={} deadThreads={}", port, dead);
            }
            if (!dead.isEmpty()) {
                connector.stop();
                connector.start();
                log.warn("[listener] port {} was closed and opened again: {} had died", port, dead);
            }
        }
    }

    // 무엇이든 HTTP 로 답하면 산 것이다. HttpClient 는 자기 selector 스레드가 같은 까닭으로 죽을 수 있어 쓰지 않는다.
    private static boolean answers(int port) {
        try {
            HttpURLConnection ask = (HttpURLConnection) URI.create("http://127.0.0.1:" + port + "/health/live").toURL()
                    .openConnection(java.net.Proxy.NO_PROXY);
            ask.setConnectTimeout(ANSWER_MS);
            ask.setReadTimeout(ANSWER_MS);
            ask.setRequestProperty("Connection", "close");
            try {
                return ask.getResponseCode() > 0;
            } finally {
                ask.disconnect();
            }
        } catch (java.io.IOException e) {
            return false;
        }
    }

    private static Set<String> deadThreads(Connector connector) {
        // 빈 포트를 고르게 한 listener 의 스레드는 이름이 달라 죽었는지 알 수 없다.
        if (connector.getPort() <= 0 || !(connector.getProtocolHandler() instanceof AbstractProtocol<?> protocol)) {
            return Set.of();
        }
        String name = protocol.getName().replace("\"", "");
        Set<String> missing = new HashSet<>(Set.of(name + "-Poller", name + "-Acceptor"));
        ThreadGroup group = Thread.currentThread().getThreadGroup();
        while (group.getParent() != null) {
            group = group.getParent();
        }
        Thread[] all = new Thread[group.activeCount() * 2 + 64];
        int count = group.enumerate(all, true);
        Arrays.stream(all, 0, count).map(Thread::getName).forEach(missing::remove);
        return missing;
    }
}
