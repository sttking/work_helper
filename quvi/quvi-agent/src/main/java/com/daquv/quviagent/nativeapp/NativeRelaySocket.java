package com.daquv.quviagent.nativeapp;

import java.io.IOException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.AbstractWebSocketHandler;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.LoginSessions;
import com.daquv.quviagent.nativeapp.NativeLinks.Link;
import com.daquv.quviagent.ops.DesktopLogs;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;

/**
 * The desktop app's one socket to this server ({@code /native/relay}). Text frames are one JSON message each; binary frames are
 * channel data (see {@link LinkChannels}); the person's answers go to {@link LinkQuestions}, {@code run_call} to {@link LinkCalls}, and the person's terminals
 * and files to {@link LinkWorkSpace}. The first message must be {@code hello}, answered {@code ready}; anything else first, or no {@code hello} in time,
 * closes the socket (1008). A message this socket does not act on is answered {@code error} and changes nothing.
 *
 * <p>The sign-in the socket was opened with is looked at again every minute, without moving its idle clock: a sign-out, an idle
 * end or a closed account ends the link (1008), so an app left running does not outlive its person's session.
 */
@Slf4j
@Component
class NativeRelaySocket extends AbstractWebSocketHandler {

    static final String PATH = "/native/relay";
    static final String USER = "quring.native.user";
    static final String COOKIE = "quring.native.cookie";
    private static final String LINK = "quring.native.link";
    private static final String RESTARTING = "restarting";
    private static final String UPDATE_WAITS = "update_waits";
    private static final int MAX_WHY_CHARS = 300;
    // A piece of a file going up is 256 KiB in base64 (RD-I35).
    private static final int MAX_TEXT_CHARS = 1024 * 1024;
    private static final int MAX_BINARY_BYTES = 1024 * 1024;
    private static final int SEND_TIME_LIMIT_MS = 10_000;
    private static final int SEND_BUFFER_LIMIT_BYTES = 8 * 1024 * 1024;
    private static final Pattern DEVICE = Pattern.compile("[\\p{L}\\p{N} ._:()-]{1,64}");
    private static final Pattern VERSION = Pattern.compile("[0-9A-Za-z.+-]{1,32}");

    private final NativeLinks links;
    private final LoginSessions sessions;
    private final Accounts accounts;
    private final ObjectProvider<LinkCalls> calls;
    private final ObjectProvider<LinkWorkSpace> workSpace;
    private final ObjectProvider<DesktopLogs> logs;
    private final ObjectProvider<AppUpdateNotices> notices;
    private final long helloMs;
    /** 앱이 새 버전을 몇 분마다 찾는가. */
    @Value("${quvi.agent.native.check-minutes:5}")
    private int checkMinutes;
    private final LinkDrain drain;
    private final ScheduledExecutorService timers = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "native-relay");
        t.setDaemon(true);
        return t;
    });

    NativeRelaySocket(NativeLinks links, LoginSessions sessions, Accounts accounts, ObjectProvider<LinkCalls> calls,
                      ObjectProvider<DesktopLogs> logs, long helloMs, long recheckMs) {
        this(links, sessions, accounts, calls, logs, new StaticListableBeanFactory().getBeanProvider(AppUpdateNotices.class), helloMs,
                recheckMs);
    }

    NativeRelaySocket(NativeLinks links, LoginSessions sessions, Accounts accounts, ObjectProvider<LinkCalls> calls,
                      ObjectProvider<DesktopLogs> logs, ObjectProvider<AppUpdateNotices> notices, long helloMs, long recheckMs) {
        this(links, sessions, accounts, calls, new StaticListableBeanFactory().getBeanProvider(LinkWorkSpace.class), logs, notices,
                LinkDrain.alone(links), helloMs, recheckMs);
    }

    @Autowired
    NativeRelaySocket(NativeLinks links, LoginSessions sessions, Accounts accounts, ObjectProvider<LinkCalls> calls,
                      ObjectProvider<LinkWorkSpace> workSpace, ObjectProvider<DesktopLogs> logs,
                      ObjectProvider<AppUpdateNotices> notices, LinkDrain drain,
                      @Value("${quvi.agent.native.relay.hello-ms:10000}") long helloMs,
                      @Value("${quvi.agent.native.relay.recheck-ms:60000}") long recheckMs) {
        this.links = links;
        this.calls = calls;
        this.workSpace = workSpace;
        this.logs = logs;
        this.notices = notices;
        this.drain = drain;
        this.sessions = sessions;
        this.accounts = accounts;
        this.helloMs = helloMs;
        timers.scheduleWithFixedDelay(this::recheck, recheckMs, recheckMs, TimeUnit.MILLISECONDS);
    }

    NativeRelaySocket(NativeLinks links, LoginSessions sessions, Accounts accounts, long helloMs, long recheckMs) {
        this(links, sessions, accounts, new StaticListableBeanFactory().getBeanProvider(LinkCalls.class),
                new StaticListableBeanFactory().getBeanProvider(DesktopLogs.class), helloMs, recheckMs);
    }

    @PreDestroy
    void stop() {
        timers.shutdownNow();
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession raw) {
        raw.setTextMessageSizeLimit(MAX_TEXT_CHARS);
        raw.setBinaryMessageSizeLimit(MAX_BINARY_BYTES);
        ScheduledFuture<?> wait = timers.schedule(() -> {
            if (raw.getAttributes().get(LINK) == null) {
                try {
                    raw.close(CloseStatus.POLICY_VIOLATION);
                } catch (IOException | RuntimeException e) {
                    // Already closed.
                }
            }
        }, helloMs, TimeUnit.MILLISECONDS);
        raw.getAttributes().put("quring.native.hello-wait", wait);
    }

    @Override
    protected void handleTextMessage(WebSocketSession raw, TextMessage frame) throws IOException {
        JsonNode message;
        try {
            message = JsonMappers.DEFAULT.readTree(frame.getPayload());
        } catch (IOException e) {
            message = null;
        }
        String type = message != null && message.path("type").isTextual() ? message.path("type").asText() : "";
        Link link = (Link) raw.getAttributes().get(LINK);
        if (link == null) {
            hello(raw, message, type);
            return;
        }
        if (message != null && (link.channels.handle(message) || link.questions.handle(message))) {
            return;
        }
        if (RESTARTING.equals(type)) {
            links.restarts(link);
            record(link, "app restarts into a new version");
            return;
        }
        if (UPDATE_WAITS.equals(type)) {
            updateWaits(link, message);
            return;
        }
        LinkWorkSpace own = workSpace.getIfAvailable();
        if (message != null && own != null && own.handle(link, message)) {
            return;
        }
        if ("run_call".equals(type)) {
            String callId = callIdOf(message.path("relayCallId"));
            LinkCalls runner = calls.getIfAvailable();
            if (callId != null && runner != null) {
                runner.runCall(link, callId);
                return;
            }
        }
        reply(link, "error", "this message is not understood here");
    }

    private void updateWaits(Link link, JsonNode message) {
        String version = message.path("version").asText("");
        String why = message.path("why").asText("").replaceAll("\\p{Cntrl}+", " ").strip();
        Instant since;
        try {
            since = Instant.parse(message.path("since").asText(""));
        } catch (DateTimeParseException e) {
            since = null;
        }
        if (since == null || why.isEmpty() || !VERSION.matcher(version).matches()) {
            reply(link, "error", "version, since and why are required");
            return;
        }
        String shown = why.length() > MAX_WHY_CHARS ? why.substring(0, MAX_WHY_CHARS) + "…" : why;
        record(link, "app " + link.device.version() + " still waits to install " + version + ", received " + since + ": " + shown);
        AppUpdateNotices tell = notices.getIfAvailable();
        if (tell != null) {
            tell.waits(new AppUpdateNotices.Waits(link.device.userId(), link.device.device(), link.device.version(), version, since, shown));
        }
    }

    private void hello(WebSocketSession raw, JsonNode message, String type) throws IOException {
        String device = message == null ? "" : message.path("device").asText("");
        String version = message == null ? "" : message.path("version").asText("");
        if (!"hello".equals(type) || !DEVICE.matcher(device).matches() || !VERSION.matcher(version).matches()) {
            raw.close(CloseStatus.POLICY_VIOLATION);
            return;
        }
        WebSocketSession session = new ConcurrentWebSocketSessionDecorator(raw, SEND_TIME_LIMIT_MS, SEND_BUFFER_LIMIT_BYTES);
        String userId = (String) raw.getAttributes().get(USER);
        Link link = links.newLink(new NativeLinks.Device(userId, device, version, Instant.now()), session, raw,
                (String) raw.getAttributes().get(COOKIE));
        link.tellsAsks = message.path("asks").asBoolean(false);
        raw.getAttributes().put(LINK, link);
        Object wait = raw.getAttributes().get("quring.native.hello-wait");
        if (wait instanceof ScheduledFuture<?> timer) {
            timer.cancel(false);
        }
        link.whenEnded(() -> record(link, "app unlinked — " + link.endCause()));
        links.add(link, message.path("beside").asBoolean(false));
        record(link, "app linked, version " + version);
        // 앱은 이 id 로 자기 로그가 누구의 것인지 가른다.
        ObjectNode ready = JsonMappers.DEFAULT.createObjectNode().put("type", "ready").put("user", userId);
        if (drain.instance() != null) {
            ready.put("instance", drain.instance());
        }
        // An older app does not read it; an app says these two only to a server that names them.
        ready.putArray("takes").add(RESTARTING).add(UPDATE_WAITS);
        // 앱이 다시 시작해 다른 인스턴스로 이어져도 여기서 도는 턴이 그 앱을 쓴다 — 교체가 끝나기를 앱이 기다리지 않아도 된다.
        ready.put("follows", true);
        if (checkMinutes > 0) {
            ready.put("checkMinutes", checkMinutes);
        }
        send(link, ready);
        drain.linked(link, message.path("handover").asBoolean(false));
    }

    // 기록이 실패해도 연결은 선다.
    private void record(Link link, String event) {
        DesktopLogs store = logs.getIfAvailable();
        if (store == null) {
            return;
        }
        try {
            store.linkEvent(link.device.userId(), link.device.device(), event);
        } catch (RuntimeException e) {
            log.warn("native link event not kept: {}", e.getClass().getSimpleName());
        }
    }

    // The call's id as the app sends it — text; an app that holds it as a number is read the same.
    private static String callIdOf(JsonNode v) {
        if (v.isTextual() && !v.asText().isEmpty() && v.asText().length() <= 64) {
            return v.asText();
        }
        return v.isIntegralNumber() && v.canConvertToLong() && v.asLong() >= 0 ? String.valueOf(v.asLong()) : null;
    }

    private static void reply(Link link, String type, String reason) {
        ObjectNode m = JsonMappers.DEFAULT.createObjectNode().put("type", type);
        if (reason != null) {
            m.put("reason", reason);
        }
        send(link, m);
    }

    private static void send(Link link, ObjectNode m) {
        try {
            link.session.sendMessage(new TextMessage(m.toString()));
        } catch (IOException | RuntimeException e) {
            // The socket is gone; its close removes the link.
        }
    }

    @Override
    protected void handleBinaryMessage(WebSocketSession raw, BinaryMessage frame) {
        Link link = (Link) raw.getAttributes().get(LINK);
        if (link != null) {
            link.channels.data(frame.getPayload());
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession raw, CloseStatus status) {
        cause(raw, "socket closed (" + status.getCode() + (status.getReason() == null ? "" : " " + status.getReason()) + ")");
        links.remove(raw);
    }

    @Override
    public void handleTransportError(WebSocketSession raw, Throwable error) {
        log.debug("native relay socket error: {}", error.getClass().getSimpleName());
        cause(raw, "transport error " + error.getClass().getSimpleName());
        links.remove(raw);
    }

    private static void cause(WebSocketSession raw, String cause) {
        if (raw.getAttributes().get(LINK) instanceof Link link) {
            link.endsBecause(cause);
        }
    }

    void recheck() {
        try {
            for (Link link : links.all()) {
                boolean live = sessions.peek(link.loginCookie).filter(link.device.userId()::equals)
                        .filter(id -> accounts.usable(id).isPresent()).isPresent();
                if (!live) {
                    link.endsBecause("the sign-in ended");
                    NativeLinks.close(link, CloseStatus.POLICY_VIOLATION);
                    links.remove(link.raw);
                }
            }
        } catch (RuntimeException e) {
            log.warn("native relay recheck failed: {}", e.getClass().getSimpleName());
        }
    }
}
