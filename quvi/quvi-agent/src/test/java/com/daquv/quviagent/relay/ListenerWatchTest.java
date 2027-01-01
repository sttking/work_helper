package com.daquv.quviagent.relay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.ServerSocket;
import java.net.URI;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import org.apache.catalina.Lifecycle;
import org.apache.catalina.connector.Connector;
import org.apache.catalina.startup.Tomcat;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.actuate.health.Status;

/**
 * boundary — a listener whose Poller thread died (a heap that ran out kills it) takes connections and answers none; the watch says so in
 * the readiness and opens that listener again in the running process, while the other listener is left alone.
 */
class ListenerWatchTest {

    @TempDir
    java.nio.file.Path base;
    private Tomcat tomcat;
    private Connector api;
    private Connector relay;

    @BeforeEach
    void start() throws Exception {
        tomcat = new Tomcat();
        tomcat.setBaseDir(base.toString());
        api = listener();
        relay = listener();
        tomcat.setConnector(api);
        tomcat.getService().addConnector(relay);
        tomcat.addContext("", base.toString());
        tomcat.start();
    }

    private static Connector listener() throws IOException {
        Connector connector = new Connector("org.apache.coyote.http11.Http11NioProtocol");
        try (ServerSocket free = new ServerSocket(0)) {
            connector.setPort(free.getLocalPort());
        }
        // as Spring Boot sets it: a stopped listener lets go of its port
        connector.setProperty("bindOnInit", "false");
        return connector;
    }

    @AfterEach
    void stop() throws Exception {
        tomcat.stop();
        tomcat.destroy();
    }

    private static Thread poller(Connector connector) {
        String name = ((org.apache.coyote.AbstractProtocol<?>) connector.getProtocolHandler()).getName().replace("\"", "");
        return Thread.getAllStackTraces().keySet().stream().filter(t -> t.getName().equals(name + "-Poller"))
                .findFirst().orElse(null);
    }

    private static boolean answers(Connector connector) {
        try {
            HttpURLConnection ask = (HttpURLConnection) URI.create("http://127.0.0.1:" + connector.getLocalPort() + "/")
                    .toURL().openConnection();
            ask.setReadTimeout(1_000);
            return ask.getResponseCode() > 0;
        } catch (IOException e) {
            return false;
        }
    }

    @Test
    @SuppressWarnings({"deprecation", "removal"})
    void aListenerWhosePollerDiedIsToldInTheReadinessAndOpenedAgain() throws Exception {
        ListenerWatch watch = new ListenerWatch();
        Map<Integer, Integer> misses = new HashMap<>();
        List<Connector> both = List.of(api, relay);
        watch.look(both, misses);
        assertThat(watch.health().getStatus()).isEqualTo(Status.UP);
        Thread untouched = poller(api);

        Thread dying = poller(relay);
        dying.stop();
        dying.join(5_000);
        assertThat(answers(relay)).as("it takes the connection and never answers").isFalse();

        watch.look(both, misses);
        assertThat(watch.health().getStatus()).as("one miss may be a long collection").isEqualTo(Status.UP);
        watch.look(both, misses);
        assertThat(watch.health().getStatus()).isEqualTo(Status.DOWN);
        assertThat(answers(relay)).as("opened again").isTrue();
        assertThat(poller(api)).as("the other listener was left alone").isSameAs(untouched);

        watch.look(both, misses);
        assertThat(watch.health().getStatus()).isEqualTo(Status.UP);
    }

    @Test
    @SuppressWarnings({"deprecation", "removal"})
    void aListenerThatCouldNotBeOpenedAgainIsTriedAgain() throws Exception {
        AtomicBoolean failed = new AtomicBoolean();
        relay.addLifecycleListener(event -> {
            if (Lifecycle.BEFORE_START_EVENT.equals(event.getType()) && failed.compareAndSet(false, true)) {
                throw new OutOfMemoryError("the heap is still full");
            }
        });
        ListenerWatch watch = new ListenerWatch();
        Map<Integer, Integer> misses = new HashMap<>();
        List<Connector> both = List.of(api, relay);
        Thread dying = poller(relay);
        dying.stop();
        dying.join(5_000);

        watch.look(both, misses);
        assertThatThrownBy(() -> watch.look(both, misses)).isInstanceOf(OutOfMemoryError.class);
        assertThat(relay.getLocalPort()).as("it holds no port").isNotPositive();
        assertThat(watch.health().getStatus()).isEqualTo(Status.DOWN);

        watch.look(both, misses);
        assertThat(answers(relay)).as("opened by the next look").isTrue();
        watch.look(both, misses);
        assertThat(watch.health().getStatus()).isEqualTo(Status.UP);
    }

    @Test
    void aListenerClosedByTheShutdownIsLeftClosed() throws Exception {
        ListenerWatch watch = new ListenerWatch();
        Map<Integer, Integer> misses = new HashMap<>();
        relay.pause();
        relay.getProtocolHandler().closeServerSocketGraceful();

        for (int i = 0; i < 3; i++) {
            watch.look(List.of(api, relay), misses);
        }
        assertThat(relay.getLocalPort()).isNotPositive();
        assertThat(watch.health().getStatus()).isEqualTo(Status.UP);
    }
}
