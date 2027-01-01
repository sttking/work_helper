package com.daquv.quviweb.agent;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import jakarta.annotation.PreDestroy;

/**
 * Hands the browser's socket to the agent's socket frame by frame, without reading a frame — what rides it (a person's access
 * token, the events) is the agent's. One browser socket is one agent socket; either side closing closes the other, and an agent
 * that is silent past the stream silence limit is closed on, as an event stream is.
 *
 * <p>No {@code Origin} check: the socket carries no cookie, and what it gives is asked for with an access token named in a frame,
 * which a page of another site does not have.
 */
@Component
public class StreamRelay extends TextWebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(StreamRelay.class);

    static final String AGENT_PATH = "/api/ws";
    // Frames from the browser carry a token and a few ids; the agent refuses anything past this too.
    private static final int MAX_BROWSER_FRAME_CHARS = 64 * 1024;
    // An event from the agent can carry a table's head or a long answer; this only stops a runaway.
    private static final int MAX_AGENT_FRAME_CHARS = 64 * 1024 * 1024;
    private static final int SEND_TIME_LIMIT_MS = 10_000;
    private static final int SEND_BUFFER_LIMIT_BYTES = 8 * 1024 * 1024;
    private static final String LINK = "quvi.web.stream.link";

    private final AgentProxySettings settings;
    private final HttpClient client;
    private final ScheduledExecutorService watchdogs = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "stream-relay-watchdog");
        thread.setDaemon(true);
        return thread;
    });

    public StreamRelay(AgentProxySettings settings) {
        this.settings = settings;
        this.client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofMillis(settings.connectTimeoutMs()))
                .build();
    }

    @PreDestroy
    void stop() {
        watchdogs.shutdownNow();
    }

    /** One browser socket and the agent socket it is joined to. */
    private final class Link implements WebSocket.Listener {
        private final WebSocketSession browser;
        private final StringBuilder partial = new StringBuilder();
        private volatile WebSocket agent;
        private volatile long heardAt = System.nanoTime();
        private volatile ScheduledFuture<?> watch;
        // The JDK socket takes one send at a time; frames to the agent are chained in the order they came.
        private CompletableFuture<?> sent = CompletableFuture.completedFuture(null);

        Link(WebSocketSession raw) {
            this.browser = new ConcurrentWebSocketSessionDecorator(raw, SEND_TIME_LIMIT_MS, SEND_BUFFER_LIMIT_BYTES);
        }

        void connect() throws Exception {
            URI target = URI.create(settings.agentUrl().replaceFirst("^http", "ws") + AGENT_PATH);
            agent = client.newWebSocketBuilder().connectTimeout(Duration.ofMillis(settings.connectTimeoutMs()))
                    .buildAsync(target, this).get(settings.connectTimeoutMs() + 1000L, TimeUnit.MILLISECONDS);
            long every = Math.max(1000L, settings.streamSilenceTimeoutMs() / 3);
            watch = watchdogs.scheduleWithFixedDelay(this::check, every, every, TimeUnit.MILLISECONDS);
        }

        // A ping keeps the agent's side talking when no subscription has anything to say; its pong is heard like a frame.
        private void check() {
            if (System.nanoTime() - heardAt > TimeUnit.MILLISECONDS.toNanos(settings.streamSilenceTimeoutMs())) {
                log.warn("agent socket silent past the limit; closing");
                closeBoth(CloseStatus.SERVER_ERROR);
                return;
            }
            chain(socket -> socket.sendPing(ByteBuffer.allocate(0)));
        }

        synchronized void toAgent(String text) {
            chain(socket -> socket.sendText(text, true));
        }

        private synchronized void chain(java.util.function.Function<WebSocket, CompletableFuture<?>> send) {
            WebSocket socket = agent;
            if (socket == null) {
                return;
            }
            sent = sent.handle((ok, failed) -> null).thenCompose(ignored -> send.apply(socket)).whenComplete((ok, failed) -> {
                if (failed != null) {
                    closeBoth(CloseStatus.SERVER_ERROR);
                }
            });
        }

        void closeBoth(CloseStatus status) {
            ScheduledFuture<?> timer = watch;
            if (timer != null) {
                timer.cancel(false);
            }
            WebSocket socket = agent;
            if (socket != null && !socket.isOutputClosed()) {
                socket.sendClose(WebSocket.NORMAL_CLOSURE, "").exceptionally(e -> {
                    socket.abort();
                    return null;
                });
            }
            try {
                browser.close(status);
            } catch (IOException e) {
                // Already closed.
            }
        }

        @Override
        public void onOpen(WebSocket socket) {
            socket.request(1);
        }

        @Override
        public CompletionStage<?> onText(WebSocket socket, CharSequence data, boolean last) {
            heardAt = System.nanoTime();
            partial.append(data);
            if (partial.length() > MAX_AGENT_FRAME_CHARS) {
                log.warn("agent frame past the limit; closing");
                closeBoth(CloseStatus.TOO_BIG_TO_PROCESS);
                return null;
            }
            if (last) {
                String text = partial.toString();
                partial.setLength(0);
                try {
                    browser.sendMessage(new TextMessage(text));
                } catch (IOException | RuntimeException e) {
                    // The browser is gone or too slow to follow; its screen opens again from the last number it holds.
                    closeBoth(CloseStatus.SERVER_ERROR);
                    return null;
                }
            }
            socket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onPong(WebSocket socket, ByteBuffer message) {
            heardAt = System.nanoTime();
            socket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onPing(WebSocket socket, ByteBuffer message) {
            heardAt = System.nanoTime();
            socket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket socket, int code, String reason) {
            closeBoth(code == WebSocket.NORMAL_CLOSURE ? CloseStatus.NORMAL : CloseStatus.SERVER_ERROR);
            return null;
        }

        @Override
        public void onError(WebSocket socket, Throwable error) {
            log.debug("agent socket error: {}", error.toString());
            closeBoth(CloseStatus.SERVER_ERROR);
        }
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession raw) throws Exception {
        raw.setTextMessageSizeLimit(MAX_BROWSER_FRAME_CHARS);
        if (settings.agentUrl().isEmpty()) {
            raw.close(CloseStatus.SERVICE_RESTARTED);
            return;
        }
        Link link = new Link(raw);
        raw.getAttributes().put(LINK, link);
        try {
            link.connect();
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            log.warn("agent socket could not be opened: {}", e instanceof TimeoutException ? "timeout"
                    : e.getClass().getSimpleName());
            raw.getAttributes().remove(LINK);
            raw.close(CloseStatus.SERVICE_RESTARTED);
        }
    }

    @Override
    protected void handleTextMessage(WebSocketSession raw, TextMessage message) {
        Link link = (Link) raw.getAttributes().get(LINK);
        if (link != null) {
            link.toAgent(message.getPayload());
        }
    }

    @Override
    public void handleTransportError(WebSocketSession raw, Throwable exception) {
        log.debug("browser socket error: {}", exception.toString());
        afterConnectionClosed(raw, CloseStatus.SERVER_ERROR);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession raw, CloseStatus status) {
        Link link = (Link) raw.getAttributes().remove(LINK);
        if (link != null) {
            link.closeBoth(status);
        }
    }
}
