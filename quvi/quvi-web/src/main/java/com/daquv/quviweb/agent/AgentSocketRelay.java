package com.daquv.quviweb.agent;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.PingMessage;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.AbstractWebSocketHandler;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.server.HandshakeInterceptor;

import jakarta.annotation.PreDestroy;
import jakarta.servlet.http.HttpServletRequest;

/**
 * A socket handed to the agent's frame by frame (text and binary) without reading one — what rides it is the agent's. The agent's
 * own socket is opened before the caller's is upgraded, with the headers the subclass says, so a caller the agent refuses is refused
 * with the agent's status and words and never gets a socket. Either side closing closes the other.
 *
 * <p>This hop keeps the connection alive past a front's read timeout by pinging the caller; an agent silent past the stream silence
 * limit is closed on, as an event stream is.
 */
abstract class AgentSocketRelay extends AbstractWebSocketHandler implements HandshakeInterceptor {

    private static final Logger log = LoggerFactory.getLogger(AgentSocketRelay.class);

    // Channel data is a TCP read of the app's PC; the agent refuses anything past this too.
    private static final int MAX_APP_FRAME_BYTES = 1024 * 1024;
    private static final int MAX_AGENT_FRAME_BYTES = 1024 * 1024;
    private static final int SEND_TIME_LIMIT_MS = 10_000;
    private static final int SEND_BUFFER_LIMIT_BYTES = 8 * 1024 * 1024;
    private static final long APP_PING_SECONDS = 25;
    private static final String LINK = "quvi.web.native.link";

    private final AgentProxySettings settings;
    private final HttpClient client;
    private final ScheduledExecutorService timers = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "native-relay-timers");
        thread.setDaemon(true);
        return thread;
    });

    AgentSocketRelay(AgentProxySettings settings) {
        this.settings = settings;
        this.client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofMillis(settings.connectTimeoutMs()))
                .build();
    }

    @PreDestroy
    void stop() {
        timers.shutdownNow();
    }

    /** One app socket and the agent socket it is joined to. Frames the agent sends before the app's socket exists wait for it. */
    private final class Link implements WebSocket.Listener {
        private volatile WebSocketSession app;
        private final List<Runnable> early = new ArrayList<>();
        private final ByteArrayOutputStream partial = new ByteArrayOutputStream();
        private boolean partialText;
        private volatile WebSocket agent;
        private volatile long heardAt = System.nanoTime();
        private volatile ScheduledFuture<?> watch;
        private volatile ScheduledFuture<?> keepalive;
        private CompletableFuture<?> sent = CompletableFuture.completedFuture(null);

        void connect(String pathAndQuery, Map<String, String> headers) throws Exception {
            URI target = URI.create(settings.agentUrl().replaceFirst("^http", "ws") + pathAndQuery);
            var builder = client.newWebSocketBuilder().connectTimeout(Duration.ofMillis(settings.connectTimeoutMs()));
            headers.forEach(builder::header);
            agent = builder.buildAsync(target, this).get(settings.connectTimeoutMs() + 1000L, TimeUnit.MILLISECONDS);
            long every = Math.max(1000L, settings.streamSilenceTimeoutMs() / 3);
            watch = timers.scheduleWithFixedDelay(this::check, every, every, TimeUnit.MILLISECONDS);
        }

        synchronized void attach(WebSocketSession raw) {
            this.app = new ConcurrentWebSocketSessionDecorator(raw, SEND_TIME_LIMIT_MS, SEND_BUFFER_LIMIT_BYTES);
            early.forEach(Runnable::run);
            early.clear();
            if (pingsCaller()) {
                keepalive = timers.scheduleWithFixedDelay(() -> toApp(() -> new PingMessage(ByteBuffer.allocate(0))),
                        APP_PING_SECONDS, APP_PING_SECONDS, TimeUnit.SECONDS);
            }
        }

        private void check() {
            if (System.nanoTime() - heardAt > TimeUnit.MILLISECONDS.toNanos(settings.streamSilenceTimeoutMs())) {
                log.warn("agent socket silent past the limit; closing");
                closeBoth(CloseStatus.SERVER_ERROR);
                return;
            }
            chain(socket -> socket.sendPing(ByteBuffer.allocate(0)));
        }

        synchronized void toAgentText(String text) {
            chain(socket -> socket.sendText(text, true));
        }

        synchronized void toAgentBinary(ByteBuffer bytes) {
            chain(socket -> socket.sendBinary(bytes, true));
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

        private synchronized void toApp(java.util.function.Supplier<org.springframework.web.socket.WebSocketMessage<?>> message) {
            Runnable send = () -> {
                try {
                    app.sendMessage(message.get());
                } catch (IOException | RuntimeException e) {
                    closeBoth(CloseStatus.SERVER_ERROR);
                }
            };
            if (app == null) {
                early.add(send);
            } else {
                send.run();
            }
        }

        void closeBoth(CloseStatus status) {
            closeBoth(status, "");
        }

        /** {@code why} is told to the agent, which cannot see the app's socket: at most 123 bytes. */
        void closeBoth(CloseStatus status, String why) {
            for (ScheduledFuture<?> timer : new ScheduledFuture<?>[] {watch, keepalive}) {
                if (timer != null) {
                    timer.cancel(false);
                }
            }
            WebSocket socket = agent;
            if (socket != null && !socket.isOutputClosed()) {
                socket.sendClose(WebSocket.NORMAL_CLOSURE, why).exceptionally(e -> {
                    socket.abort();
                    return null;
                });
            }
            WebSocketSession session = app;
            if (session != null) {
                try {
                    session.close(status);
                } catch (IOException e) {
                    // Already closed.
                }
            }
        }

        @Override
        public void onOpen(WebSocket socket) {
            socket.request(1);
        }

        @Override
        public CompletionStage<?> onText(WebSocket socket, CharSequence data, boolean last) {
            heardAt = System.nanoTime();
            if (!collect(data.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8), true, last)) {
                return null;
            }
            socket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onBinary(WebSocket socket, ByteBuffer data, boolean last) {
            heardAt = System.nanoTime();
            byte[] bytes = new byte[data.remaining()];
            data.get(bytes);
            if (!collect(bytes, false, last)) {
                return null;
            }
            socket.request(1);
            return null;
        }

        // A message arrives in pieces; one is sent on to the app when it is whole.
        private synchronized boolean collect(byte[] piece, boolean text, boolean last) {
            partial.write(piece, 0, piece.length);
            partialText = text;
            if (partial.size() > MAX_AGENT_FRAME_BYTES) {
                log.warn("agent frame past the limit; closing");
                closeBoth(CloseStatus.TOO_BIG_TO_PROCESS);
                return false;
            }
            if (last) {
                byte[] whole = partial.toByteArray();
                partial.reset();
                if (partialText) {
                    toApp(() -> new TextMessage(new String(whole, java.nio.charset.StandardCharsets.UTF_8)));
                } else {
                    toApp(() -> new BinaryMessage(whole));
                }
            }
            return true;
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
            closeBoth(code == WebSocket.NORMAL_CLOSURE ? CloseStatus.NORMAL : new CloseStatus(code, reason));
            return null;
        }

        @Override
        public void onError(WebSocket socket, Throwable error) {
            log.debug("agent socket error: {}", error.toString());
            closeBoth(CloseStatus.SERVER_ERROR);
        }
    }

    // ---- the app's side ----

    /** The agent's path with its query, for this caller's request. */
    abstract String agentPath(HttpServletRequest request);

    /**
     * The headers to open the agent's socket with, or null when the caller has nothing to be judged by — then it is refused as
     * not signed in without troubling the agent.
     */
    abstract Map<String, String> agentHeaders(HttpServletRequest request);

    /** Whether this hop keeps the caller's connection alive by itself; no where the two ends agreed on how often they talk. */
    boolean pingsCaller() {
        return true;
    }

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler handler,
                                   Map<String, Object> attributes) {
        if (settings.agentUrl().isEmpty() || !(request instanceof ServletServerHttpRequest servlet)) {
            response.setStatusCode(HttpStatus.SERVICE_UNAVAILABLE);
            return false;
        }
        HttpServletRequest http = servlet.getServletRequest();
        Map<String, String> headers = agentHeaders(http);
        if (headers == null) {
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }
        Link link = new Link();
        try {
            link.connect(agentPath(http), headers);
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            Throwable cause = e instanceof java.util.concurrent.ExecutionException || e instanceof CompletionException ? e.getCause() : e;
            if (cause instanceof WebSocketHandshakeException refused) {
                // The agent's own answer: not signed in (401), not allowed (403), unreadable (400) — with its line of words.
                response.setStatusCode(HttpStatus.valueOf(refused.getResponse().statusCode()));
                writeLine(response, refused);
            } else {
                log.warn("agent socket could not be opened: {}", e.getClass().getSimpleName());
                response.setStatusCode(HttpStatus.SERVICE_UNAVAILABLE);
            }
            link.closeBoth(CloseStatus.SERVER_ERROR);
            return false;
        }
        attributes.put(LINK, link);
        return true;
    }

    // The agent's refusal may carry one line of words; whatever the client library gives of it is passed on, at most a line.
    private static void writeLine(ServerHttpResponse response, WebSocketHandshakeException refused) {
        try {
            Object body = refused.getResponse().body();
            byte[] bytes = null;
            if (body instanceof java.io.InputStream in) {
                bytes = in.readNBytes(1024);
            } else if (body instanceof String text) {
                bytes = text.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            } else if (body instanceof byte[] raw) {
                bytes = raw;
            }
            if (bytes != null && bytes.length > 0) {
                response.getHeaders().add("Content-Type", "text/plain; charset=utf-8");
                response.getBody().write(bytes);
            }
        } catch (IOException | RuntimeException e) {
            // The status is what matters.
        }
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler handler, Exception exception) {
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession raw) {
        raw.setTextMessageSizeLimit(MAX_APP_FRAME_BYTES);
        raw.setBinaryMessageSizeLimit(MAX_APP_FRAME_BYTES);
        Link link = (Link) raw.getAttributes().get(LINK);
        if (link != null) {
            link.attach(raw);
        }
    }

    @Override
    protected void handleTextMessage(WebSocketSession raw, TextMessage message) {
        Link link = (Link) raw.getAttributes().get(LINK);
        if (link != null) {
            link.toAgentText(message.getPayload());
        }
    }

    @Override
    protected void handleBinaryMessage(WebSocketSession raw, BinaryMessage message) {
        Link link = (Link) raw.getAttributes().get(LINK);
        if (link != null) {
            link.toAgentBinary(message.getPayload());
        }
    }

    @Override
    public void handleTransportError(WebSocketSession raw, Throwable exception) {
        log.debug("app socket error: {}", exception.toString());
        closed(raw, CloseStatus.SERVER_ERROR, "app side: " + exception.getClass().getSimpleName());
    }

    @Override
    public void afterConnectionClosed(WebSocketSession raw, CloseStatus status) {
        closed(raw, status, "app side: " + status.getCode());
    }

    private static void closed(WebSocketSession raw, CloseStatus status, String why) {
        Link link = (Link) raw.getAttributes().remove(LINK);
        if (link != null) {
            link.closeBoth(status, why);
        }
    }
}
