package com.daquv.quviweb.logship;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import com.sun.net.httpserver.HttpServer;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * boundary — what this server sends quring-agent's log intake: one POST per batch with the key the two quring servers share, the
 * lines in order. A quring-agent that is down or refuses costs the batch and nothing else: the push neither throws nor retries,
 * and says so once, not every tick. Nothing of quvi-data is involved — no call key, no acting person.
 *
 * Rule: OBS-I13
 */
class LogPusherTest {

    private HttpServer server;
    private final List<String> bodies = new CopyOnWriteArrayList<>();
    private final List<String> auth = new CopyOnWriteArrayList<>();
    private final AtomicInteger status = new AtomicInteger(200);

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/internal/logs/ingest", exchange -> {
            bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            auth.add(exchange.getRequestHeaders().getFirst("Authorization"));
            exchange.sendResponseHeaders(status.get(), -1);
            exchange.close();
        });
        server.start();
        LogShipQueue.drainTo(new ArrayList<>(), Integer.MAX_VALUE);
        LogShipQueue.drainDropped();
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
        LogShipQueue.drainTo(new ArrayList<>(), Integer.MAX_VALUE);
        LogShipQueue.drainDropped();
    }

    private LogPusher pusher(String url, int batchSize) {
        return new LogPusher(new LogShipSettings(url, "the-key", batchSize, 5000, 2000));
    }

    private String address() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @Test
    void aBatchIsOnePostWithTheSharedKeyAndNoSourceNameOrPerson() {
        LogShipQueue.offer("line one");
        LogShipQueue.offer("line two");

        pusher(address() + "/", 500).flush();

        assertThat(bodies).singleElement().satisfies(body -> {
            assertThat(body).doesNotContain("sourceName");
            assertThat(body.indexOf("line one")).isPositive().isLessThan(body.indexOf("line two"));
        });
        assertThat(auth).containsExactly("Bearer the-key");
    }

    @Test
    void moreThanOneBatchWaitingIsSentInTheSameTick() {
        for (int i = 0; i < 5; i++) {
            LogShipQueue.offer("line " + i);
        }

        pusher(address(), 2).flush();

        assertThat(bodies).hasSize(3);
    }

    @Test
    void aRefusingAgentDropsTheBatchWithoutRetryAndSaysSoOnceWithoutTheKeyOrTheAddress() {
        ch.qos.logback.classic.Logger own = (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(LogPusher.class);
        ListAppender<ILoggingEvent> written = new ListAppender<>();
        written.start();
        own.addAppender(written);
        try {
            status.set(401);
            LogShipQueue.offer("line one");
            LogPusher pusher = pusher(address(), 500);

            pusher.flush();
            LogShipQueue.offer("line two");
            pusher.flush();

            assertThat(bodies).as("each batch is tried once, none is sent again").hasSize(2);
            assertThat(written.list).filteredOn(e -> e.getLevel() == Level.WARN).singleElement()
                    .satisfies(e -> assertThat(e.getFormattedMessage()).doesNotContain("the-key").doesNotContain("127.0.0.1"));
        } finally {
            own.detachAppender(written);
        }
    }

    @Test
    void anAgentThatIsNotThereDoesNotThrow() {
        LogShipQueue.offer("line one");

        pusher("http://127.0.0.1:1", 500).flush();

        assertThat(bodies).isEmpty();
    }

    @Test
    void withTheSettingsOffNothingIsSent() {
        LogShipSettings off = new LogShipSettings(address(), "", 500, 5000, 2000);

        assertThat(off.enabled()).isFalse();
    }
}
