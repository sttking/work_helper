package com.daquv.quviagent.stream;

import java.io.IOException;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.session.SessionFeeds;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;

/**
 * The conversation and session-list streams over one socket, for a browser behind a front that buffers SSE.
 * It carries the same events as the SSE routes, under the same identity rule and with the same resume numbers.
 *
 * <p>The socket has no header to carry the access token, so every {@code subscribe} frame names its own — checked when that
 * subscription opens, as an SSE request's header is, and the sign-in behind it asked about while it is open. A subscription ends by an {@code end} frame (the reader opens again from
 * its last number) or by {@code unsubscribe}; closing the socket ends them all.
 */
@Slf4j
@Component
class StreamSocket extends TextWebSocketHandler {

    static final String PATH = "/api/ws";
    static final int MAX_FRAME_CHARS = 64 * 1024;
    private static final int MAX_SUBSCRIPTIONS = 32;
    private static final int MAX_SUB_CHARS = 64;
    private static final int SEND_TIME_LIMIT_MS = 10_000;
    private static final int SEND_BUFFER_LIMIT_BYTES = 8 * 1024 * 1024;
    private static final String CONNECTION = "quring.stream.connection";

    private final IdentityVerifier identity;
    private final SessionFeeds sessionFeeds;
    private final ObjectMapper json;
    private final long firstSubscriptionMs;
    private final ExecutorService feeds = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "socket-stream");
        t.setDaemon(true);
        return t;
    });
    private final ScheduledExecutorService idle = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "socket-stream-idle");
        t.setDaemon(true);
        return t;
    });

    // A socket that never subscribes is not a reader; it must not hold a connection open.
    StreamSocket(IdentityVerifier identity, SessionFeeds sessionFeeds, ObjectMapper json,
                 @Value("${quvi.agent.stream-socket.first-subscription-ms:30000}") long firstSubscriptionMs) {
        this.identity = identity;
        this.sessionFeeds = sessionFeeds;
        this.json = json;
        this.firstSubscriptionMs = firstSubscriptionMs;
    }

    @PreDestroy
    void stop() {
        feeds.shutdownNow();
        idle.shutdownNow();
    }

    /** One open socket: what it holds is its subscriptions, by the name the reader gave each. */
    private final class Connection {
        final WebSocketSession session;
        final Map<String, Subscription> subscriptions = new ConcurrentHashMap<>();
        volatile ScheduledFuture<?> firstSubscription;

        Connection(WebSocketSession raw) {
            this.session = new ConcurrentWebSocketSessionDecorator(raw, SEND_TIME_LIMIT_MS, SEND_BUFFER_LIMIT_BYTES);
        }

        void send(String frame) throws IOException {
            try {
                session.sendMessage(new TextMessage(frame));
            } catch (RuntimeException e) {
                // The decorator gave up on a reader that does not keep up and closed the socket.
                throw new IOException(e);
            }
        }

        void sendQuietly(String frame) {
            try {
                send(frame);
            } catch (IOException e) {
                // The socket is gone; closing already ended every subscription.
            }
        }

        void refuse(String sub, int status, String code, String message) {
            ObjectNode frame = json.createObjectNode().put("op", "error");
            if (sub != null) {
                frame.put("sub", sub);
            }
            frame.put("status", status);
            frame.putObject("error").put("code", code).put("message", message);
            sendQuietly(frame.toString());
        }

        void cancel(String sub) {
            Subscription s = subscriptions.remove(sub);
            if (s != null) {
                s.cancel();
            }
        }

        // From the first subscription on, a moment without one - the reader swaps one for another - is not a socket nobody reads.
        void stopWaitingForTheFirst() {
            ScheduledFuture<?> timer = firstSubscription;
            if (timer != null) {
                timer.cancel(false);
            }
        }

        void cancelAll() {
            stopWaitingForTheFirst();
            subscriptions.keySet().forEach(this::cancel);
        }
    }

    private static final class Subscription {
        private Future<?> running;
        private boolean cancelled;

        synchronized void started(Future<?> future) {
            running = future;
            if (cancelled) {
                future.cancel(true);
            }
        }

        synchronized void cancel() {
            cancelled = true;
            if (running != null) {
                running.cancel(true);
            }
        }

        // One at a time with cancel: a thread interrupted while it writes makes the container close the whole socket, and with it
        // every other subscription on it. So the interrupt waits for the frame being written, and no frame is written after it.
        synchronized void send(Connection connection, String frame) throws IOException {
            if (cancelled) {
                throw new IOException("the subscription was taken down");
            }
            connection.send(frame);
        }
    }

    private final class SocketSink implements FeedSink {
        private final Connection connection;
        private final String sub;
        private final Subscription subscription;

        SocketSink(Connection connection, String sub, Subscription subscription) {
            this.connection = connection;
            this.sub = sub;
            this.subscription = subscription;
        }

        @Override
        public void send(String id, String event, String data) throws IOException {
            // The data is already JSON text; it goes in as it is, not parsed and written again.
            StringBuilder frame = new StringBuilder("{\"op\":\"event\",\"sub\":").append(quoted(sub));
            if (id != null) {
                frame.append(",\"id\":").append(quoted(id));
            }
            if (event != null) {
                frame.append(",\"event\":").append(quoted(event));
            }
            subscription.send(connection, frame.append(",\"data\":").append(data).append('}').toString());
        }

        @Override
        public void complete() {
            end();
        }

        @Override
        public void fail(Throwable cause) {
            end();
        }

        // A subscription the reader already took down says nothing more — its name may be in use again.
        private void end() {
            if (connection.subscriptions.remove(sub, subscription)) {
                connection.sendQuietly("{\"op\":\"end\",\"sub\":" + quoted(sub) + "}");
            }
        }
    }

    private String quoted(String text) {
        try {
            return json.writeValueAsString(text);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession raw) {
        raw.setTextMessageSizeLimit(MAX_FRAME_CHARS);
        Connection connection = new Connection(raw);
        raw.getAttributes().put(CONNECTION, connection);
        connection.firstSubscription = idle.schedule(() -> {
            if (connection.subscriptions.isEmpty()) {
                close(raw, CloseStatus.POLICY_VIOLATION);
            }
        }, firstSubscriptionMs, TimeUnit.MILLISECONDS);
    }

    @Override
    protected void handleTextMessage(WebSocketSession raw, TextMessage message) {
        Connection connection = (Connection) raw.getAttributes().get(CONNECTION);
        JsonNode frame;
        try {
            frame = json.readTree(message.getPayload());
        } catch (IOException e) {
            connection.refuse(null, 400, "request.invalid", "frame is not JSON");
            return;
        }
        String sub = frame.path("sub").asText("");
        switch (frame.path("op").asText("")) {
            case "subscribe" -> subscribe(connection, sub, frame);
            case "unsubscribe" -> connection.cancel(sub);
            default -> connection.refuse(sub.isEmpty() ? null : sub, 400, "request.invalid", "unknown op");
        }
    }

    private void subscribe(Connection connection, String sub, JsonNode frame) {
        if (sub.isEmpty() || sub.length() > MAX_SUB_CHARS) {
            connection.refuse(null, 400, "request.invalid", "sub is required");
            return;
        }
        String authorization = "Bearer " + frame.path("token").asText("");
        Optional<PersonKey> person = identity.verify(authorization);
        if (person.isEmpty()) {
            connection.refuse(sub, 401, "auth.required", "identity token required");
            return;
        }
        String owner = person.get().ownerId();
        long after = Math.max(0, frame.path("after").asLong(0));
        Optional<Feed> feed;
        switch (frame.path("stream").asText("")) {
            case "session" -> {
                feed = sessionFeeds.conversation(owner, frame.path("sessionId").asText(""), after,
                        frame.path("turns").asInt(0));
                if (feed.isEmpty()) {
                    connection.refuse(sub, 404, "session.notFound", "no such session");
                    return;
                }
            }
            case "sessions" -> feed = Optional.of(sessionFeeds.list(owner));
            default -> {
                connection.refuse(sub, 400, "request.invalid", "unknown stream");
                return;
            }
        }
        Subscription subscription = new Subscription();
        if (connection.subscriptions.size() >= MAX_SUBSCRIPTIONS
                || connection.subscriptions.putIfAbsent(sub, subscription) != null) {
            connection.refuse(sub, 429, "request.invalid", "too many subscriptions or the name is in use");
            return;
        }
        connection.stopWaitingForTheFirst();
        try {
            connection.send("{\"op\":\"subscribed\",\"sub\":" + quoted(sub) + "}");
        } catch (IOException e) {
            connection.cancel(sub);
            return;
        }
        FeedSink sink = new StandingSink(new SocketSink(connection, sub, subscription), identity.standing(authorization));
        subscription.started(feeds.submit(() -> feed.get().run(sink)));
    }

    @Override
    public void handleTransportError(WebSocketSession raw, Throwable exception) {
        log.debug("stream socket transport error: {}", exception.toString());
        close(raw, CloseStatus.SERVER_ERROR);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession raw, CloseStatus status) {
        Connection connection = (Connection) raw.getAttributes().get(CONNECTION);
        if (connection != null) {
            connection.cancelAll();
        }
    }

    private static void close(WebSocketSession raw, CloseStatus status) {
        try {
            raw.close(status);
        } catch (IOException e) {
            // Already closed.
        }
    }
}
