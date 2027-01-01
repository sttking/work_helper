package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.PersonMcpTokens;
import com.daquv.quviagent.identity.PersonRuns;
import com.daquv.quviagent.identity.TestPeople;
import com.daquv.quviagent.store.SessionStore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * boundary — the socket (web↔agent, {@code /api/ws}) carries the conversation and session-list streams as the
 * SSE routes do: the same events under the same numbers, resumed from the last number, for the same people only.
 *
 * Rule: SHL-C4
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "test.mcp-server.url=http://127.0.0.1:1/mcp", "test.llm.model-type=vllm", "test.llm.model=test-model",
        "quvi.agent.stream-socket.first-subscription-ms=1500"})
class SessionSocketTest {

    @TestConfiguration
    static class Beans {
        @Bean
        @Primary
        IdentityVerifier testIdentityVerifier() {
            return TestPeople.verifier();
        }

        @Bean
        @Primary
        PersonRuns testPersonRuns() {
            return TestPeople.runs();
        }

        @Bean
        @Primary
        PersonMcpTokens testPersonMcpTokens() {
            return TestPeople.mcpTokens();
        }

        @Bean
        @Primary
        StubAdapter stubAdapter(SessionStore store) {
            return new StubAdapter(store);
        }
    }

    private static final String ADA = "Bearer https://idp.example/realm|ada";
    private static final String BOB = "Bearer https://idp.example/realm|bob";
    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort
    private int port;
    @Autowired
    private StubAdapter adapter;
    @Autowired
    private JdbcTemplate jdbc;

    private final HttpClient http = HttpClient.newHttpClient();
    private final List<AutoCloseable> open = new ArrayList<>();

    @BeforeEach
    void clean() {
        adapter.drain();
        jdbc.update("DELETE FROM quring_audit_log");
        jdbc.update("DELETE FROM quring_text_store");
        jdbc.update("DELETE FROM quring_node");
        jdbc.update("DELETE FROM quring_event");
        jdbc.update("DELETE FROM quring_session_member");
        jdbc.update("DELETE FROM quring_generation");
        jdbc.update("DELETE FROM quring_workflow");
        jdbc.update("DELETE FROM quring_session");
    }

    @AfterEach
    void closeAll() throws Exception {
        for (AutoCloseable c : open) {
            c.close();
        }
    }

    private static String token(String auth) {
        return auth.substring("Bearer ".length());
    }

    private JsonNode post(String path, String auth, String body) throws Exception {
        HttpResponse<String> response = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Authorization", auth).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(path).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private String create(String auth) throws Exception {
        return post("/api/sessions", auth, "{\"clientRequestId\":\"r-" + System.nanoTime() + "\"}").path("id").asText();
    }

    private void say(String id, String text) throws Exception {
        post("/api/sessions/" + id + "/messages", ADA,
                "{\"text\":\"" + text + "\",\"clientRequestId\":\"m-" + System.nanoTime() + "\"}");
    }

    // ===== the two carriers =====

    /** One event as a reader got it: its resume number and its JSON. */
    private record Seen(String id, JsonNode data) {
    }

    /** An open SSE connection — what it was given, pings left out. */
    private BlockingQueue<Seen> sse(String path, String auth, String lastEventId) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Authorization", auth).header("Accept", "text/event-stream");
        if (lastEventId != null) {
            request.header("Last-Event-ID", lastEventId);
        }
        HttpResponse<InputStream> response = http.send(request.build(), HttpResponse.BodyHandlers.ofInputStream());
        assertThat(response.statusCode()).isEqualTo(200);
        open.add(response.body());
        BlockingQueue<Seen> events = new LinkedBlockingQueue<>();
        Thread reader = new Thread(() -> {
            try (BufferedReader lines = new BufferedReader(new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
                String id = null;
                String name = null;
                for (String line = lines.readLine(); line != null; line = lines.readLine()) {
                    if (line.startsWith("id:")) {
                        id = line.substring(3).strip();
                    } else if (line.startsWith("event:")) {
                        name = line.substring(6).strip();
                    } else if (line.startsWith("data:")) {
                        if (!"ping".equals(name)) {
                            events.add(new Seen(id, JSON.readTree(line.substring(5).strip())));
                        }
                    } else if (line.isEmpty()) {
                        id = null;
                        name = null;
                    }
                }
            } catch (IOException closed) {
                // the test closed the stream
            }
        }, "sse-reader");
        reader.setDaemon(true);
        reader.start();
        return events;
    }

    /** An open socket — every frame the agent sent, as JSON. */
    private final class Socket implements AutoCloseable {
        // By subscription: a frame of one is never lost to a wait on another. Frames of no subscription are under "".
        final Map<String, BlockingQueue<JsonNode>> frames = new ConcurrentHashMap<>();
        final BlockingQueue<Integer> closed = new LinkedBlockingQueue<>();
        private final WebSocket socket;

        Socket() throws Exception {
            StringBuilder partial = new StringBuilder();
            socket = http.newWebSocketBuilder().buildAsync(URI.create("ws://127.0.0.1:" + port + "/api/ws"),
                    new WebSocket.Listener() {
                        @Override
                        public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
                            partial.append(data);
                            if (last) {
                                try {
                                    JsonNode frame = JSON.readTree(partial.toString());
                                    framesOf(frame.path("sub").asText("")).add(frame);
                                } catch (IOException e) {
                                    throw new IllegalStateException(e);
                                }
                                partial.setLength(0);
                            }
                            ws.request(1);
                            return null;
                        }

                        @Override
                        public CompletionStage<?> onClose(WebSocket ws, int code, String reason) {
                            closed.add(code);
                            return null;
                        }
                    }).get(10, TimeUnit.SECONDS);
            socket.request(1);
            open.add(this);
        }

        void subscribe(String sub, String stream, String auth, String sessionId, Long after) throws Exception {
            StringBuilder frame = new StringBuilder("{\"op\":\"subscribe\",\"sub\":\"" + sub + "\",\"stream\":\"" + stream
                    + "\",\"token\":\"" + token(auth) + "\"");
            if (sessionId != null) {
                frame.append(",\"sessionId\":\"").append(sessionId).append('"');
            }
            if (after != null) {
                frame.append(",\"after\":").append(after);
            }
            socket.sendText(frame.append('}').toString(), true).get(10, TimeUnit.SECONDS);
        }

        void unsubscribe(String sub) throws Exception {
            socket.sendText("{\"op\":\"unsubscribe\",\"sub\":\"" + sub + "\"}", true).get(10, TimeUnit.SECONDS);
        }

        BlockingQueue<JsonNode> framesOf(String sub) {
            return frames.computeIfAbsent(sub, k -> new LinkedBlockingQueue<>());
        }

        JsonNode next(String sub) throws Exception {
            JsonNode frame = framesOf(sub).poll(10, TimeUnit.SECONDS);
            assertThat(frame).as("a frame within 10 s").isNotNull();
            return frame;
        }

        /** What the subscription was given up to the first event that is wanted — pings left out. */
        List<Seen> until(String sub, Predicate<JsonNode> wanted) throws Exception {
            List<Seen> got = new ArrayList<>();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            while (System.nanoTime() < deadline) {
                JsonNode frame = framesOf(sub).poll(200, TimeUnit.MILLISECONDS);
                if (frame == null || !"event".equals(frame.path("op").asText()) || "ping".equals(frame.path("event").asText())) {
                    continue;
                }
                got.add(new Seen(frame.has("id") ? frame.path("id").asText() : null, frame.get("data")));
                if (wanted.test(frame.get("data"))) {
                    return got;
                }
            }
            throw new AssertionError("the event did not arrive; got " + got);
        }

        @Override
        public void close() {
            socket.abort();
        }
    }

    private static Predicate<JsonNode> type(String type) {
        return data -> type.equals(data.path("type").asText());
    }

    private static List<String> types(List<Seen> events) {
        return events.stream().map(e -> e.data().path("type").asText()).toList();
    }

    private static List<Seen> until(BlockingQueue<Seen> events, Predicate<JsonNode> wanted) throws Exception {
        List<Seen> got = new ArrayList<>();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < deadline) {
            Seen next = events.poll(200, TimeUnit.MILLISECONDS);
            if (next == null) {
                continue;
            }
            got.add(next);
            if (wanted.test(next.data())) {
                return got;
            }
        }
        throw new AssertionError("the event did not arrive; got " + got);
    }

    /** Waits for the first event and leaves it in the queue. */
    private static void somethingCame(BlockingQueue<?> events) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (events.isEmpty()) {
            assertThat(System.nanoTime()).as("a first event within 20 s").isLessThan(deadline);
            Thread.sleep(5);
        }
    }

    // ===== tests =====

    @Test
    void aSocketGivesTheEventsOfTheSseStreamUnderTheSameNumbers() throws Exception {
        String id = create(ADA);
        BlockingQueue<Seen> sse = sse("/api/sessions/" + id + "/stream", ADA, null);
        Socket socket = new Socket();
        socket.subscribe("s1", "session", ADA, id, null);
        assertThat(socket.next("s1").path("op").asText()).isEqualTo("subscribed");
        // "subscribed" comes before the feed is attached; the state it opens with comes after. Until then a live event is not its to give.
        somethingCame(sse);
        somethingCame(socket.framesOf("s1"));

        say(id, "list the tables");
        adapter.step(3);

        List<Seen> bySse = until(sse, type("workflow.completed"));
        List<Seen> bySocket = socket.until("s1", type("workflow.completed"));
        turnsEnded(id, 1);
        assertThat(types(bySocket)).containsSubsequence("session.updated", "workflow.started", "message.completed",
                "workflow.completed");
        assertThat(bySocket).extracting(Seen::id).isEqualTo(bySse.stream().map(Seen::id).toList());
        assertThat(bySocket).extracting(Seen::data).isEqualTo(bySse.stream().map(Seen::data).toList());
    }

    @Test
    void aSocketReopenedAtTheLastNumberGetsOnlyWhatCameAfterItAndThenGoesLive() throws Exception {
        String id = create(ADA);
        Socket first = new Socket();
        first.subscribe("s1", "session", ADA, id, null);
        say(id, "go");
        List<Seen> seen = first.until("s1", data -> "message.started".equals(data.path("type").asText())
                && "agentMessage".equals(data.path("message").path("type").asText()));
        String lastId = seen.get(seen.size() - 1).id();
        first.close();
        adapter.step(3);
        turnsEnded(id, 1);

        Socket second = new Socket();
        second.subscribe("s2", "session", ADA, id, Long.parseLong(lastId));
        List<Seen> replayed = second.until("s2", type("workflow.completed"));

        assertThat(replayed).allSatisfy(e -> assertThat(Long.parseLong(e.id())).isGreaterThan(Long.parseLong(lastId)));
        assertThat(replayed.stream().filter(e -> "message.completed".equals(e.data().path("type").asText()))
                .map(e -> e.data().path("message").path("text").asText()).toList()).contains("Three tables.");
        assertThat(types(replayed)).doesNotContain("message.delta");

        say(id, "again");
        assertThat(types(second.until("s2", type("message.started")))).contains("workflow.started");
        adapter.step(3);
        turnsEnded(id, 2);
    }

    @Test
    void aSubscriptionIsRefusedForAnUnknownTokenOrAConversationOfSomeoneElseAndTheSocketStaysOpen() throws Exception {
        String id = create(ADA);
        Socket socket = new Socket();

        socket.subscribe("bad", "session", "Bearer not-a-token", id, null);
        JsonNode noToken = socket.next("bad");
        socket.subscribe("other", "session", BOB, id, null);
        JsonNode notHis = socket.next("other");
        socket.subscribe("missing", "session", ADA, "no-such-session", null);
        JsonNode missing = socket.next("missing");
        socket.subscribe("odd", "weather", ADA, null, null);
        JsonNode unknown = socket.next("odd");

        assertThat(noToken.path("op").asText()).isEqualTo("error");
        assertThat(noToken.path("sub").asText()).isEqualTo("bad");
        assertThat(noToken.path("status").asInt()).isEqualTo(401);
        assertThat(noToken.path("error").path("code").asText()).isEqualTo("auth.required");
        assertThat(notHis.path("status").asInt()).as("not a participant = not there").isEqualTo(404);
        assertThat(notHis.path("error")).isEqualTo(missing.path("error"));
        assertThat(unknown.path("status").asInt()).isEqualTo(400);
        socket.subscribe("fine", "session", ADA, id, null);
        assertThat(socket.next("fine").path("op").asText()).isEqualTo("subscribed");
    }

    @Test
    void unsubscribingStopsTheFramesAndFreesTheName() throws Exception {
        String id = create(ADA);
        Socket socket = new Socket();
        socket.subscribe("s1", "session", ADA, id, null);
        socket.until("s1", type("session.updated"));

        socket.unsubscribe("s1");
        socket.subscribe("s1", "session", ADA, id, null);
        List<Seen> again = socket.until("s1", type("session.updated"));

        assertThat(again).as("a new subscription of the same name starts from the beginning").isNotEmpty();
        // the old one said nothing more on its way out — an end frame would have closed the new one
        say(id, "hi");
        assertThat(types(socket.until("s1", type("workflow.started")))).contains("workflow.started");
        adapter.step(3);
        turnsEnded(id, 1);
    }

    // 2026-12-25: taking a subscription down while one of its frames was being written interrupted the write, and the container
    // answered by closing the socket (1001) with every other subscription on it. The timer for a socket that never subscribes
    // closed it too (1008), when it fired between one subscription and the next.
    @Test
    void takingASubscriptionDownWhileItIsWrittenToLeavesTheSocketOpen() throws Exception {
        String id = create(ADA);
        Socket socket = new Socket();
        for (int i = 0; i < 300; i++) {
            String sub = "s" + i;
            socket.subscribe(sub, "session", ADA, id, null);
            if (i % 3 == 0) {
                socket.next(sub);
            }
            socket.unsubscribe(sub);
        }

        socket.subscribe("last", "session", ADA, id, null);
        assertThat(socket.until("last", type("session.updated"))).isNotEmpty();
        assertThat(socket.closed).as("the socket was never closed").isEmpty();
    }

    @Test
    void theListStreamRidesTheSameSocketAsAConversation() throws Exception {
        String id = create(ADA);
        Socket socket = new Socket();
        socket.subscribe("list", "sessions", ADA, null, null);
        socket.subscribe("chat", "session", ADA, id, null);

        say(id, "hi");
        adapter.step(3);

        assertThat(socket.until("list", data -> "session.changed".equals(data.path("type").asText())
                && id.equals(data.path("sessionId").asText()))).isNotEmpty();
        assertThat(types(socket.until("chat", type("workflow.completed")))).contains("workflow.started");
        turnsEnded(id, 1);
    }

    @Test
    void aSocketThatNeverSubscribesIsClosed() throws Exception {
        Socket idle = new Socket();

        Integer code = idle.closed.poll(10, TimeUnit.SECONDS);

        assertThat(code).as("closed with a policy-violation").isEqualTo(1008);
    }

    // A turn left running holds the stub's permits for the next test.
    private void turnsEnded(String id, int count) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < deadline) {
            Integer done = jdbc.queryForObject("SELECT COUNT(*) FROM quring_workflow WHERE session_id = ?"
                    + " AND workflow_type = 'AGENT' AND workflow_status <> 'running'", Integer.class, id);
            if (done != null && done >= count) {
                return;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("the turn did not end");
    }
}
