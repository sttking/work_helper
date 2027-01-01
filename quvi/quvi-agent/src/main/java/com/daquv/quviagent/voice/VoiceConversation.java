package com.daquv.quviagent.voice;

import java.io.IOException;
import java.net.http.WebSocket;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;

import com.daquv.quviagent.llm.gemini.GeminiLive;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.extern.slf4j.Slf4j;

/**
 * 화면의 연결 하나와 그 모델의 연결. 모델의 연결은 10분쯤이면 끊기므로, 끊기 전에 모델이 알리면 아무도 말하지 않는 틈에 같은 대화를 잇는
 * 새 연결로 옮긴다. 옮기는 동안 화면이 보낸 것은 모아 두었다가 새 연결에 준다 — 화면은 모른다.
 *
 * <p>모델이나 중계가 한 말은 로그에만 남기고 화면에는 {@code error.code} 로 나눠 알린다.
 */
@Slf4j
final class VoiceConversation {

    private static final int MAX_REASON_CHARS = 300;
    private static final int SEND_TIME_LIMIT_MS = 10_000;
    private static final int SEND_BUFFER_LIMIT_BYTES = 8 * 1024 * 1024;
    /** 화면이 {@code note} 로 알리는 일. 여기 없는 말은 버린다 — 말의 글이 이 길로 로그에 닿지 않게. */
    static final Set<String> HAPPENINGS = Set.of("noticed", "nod", "stopped", "meant", "notMeant", "noAnswer", "wentOn",
            "lapsed", "step", "gap", "pause", "left", "spoke", "answered");
    /** {@code notMeant}·{@code noAnswer} 의 까닭. 여기 없는 말은 버린다. */
    static final Set<String> WHYS = Set.of("judged", "empty", "silent", "heard", "dropped");
    /** provider 가 정한 이름의 꼴 — 글이 이 길로 로그에 닿지 않게. */
    private static final Pattern REASON = Pattern.compile("[A-Z_]{1,60}");
    /** 화면의 연결을 넘겨주는 쪽이 붙이는 말: 화면 쪽이 끊었고, 그 close code 나 오류의 이름. 다른 말은 버린다. */
    private static final Pattern SCREEN_SIDE = Pattern.compile("app side: [A-Za-z0-9]{1,60}");
    /** {@code step} 에 붙는 도구. 여기 없는 것은 앱이 지은 이름이라 {@code app} 으로 적는다. */
    static final Set<String> TOOLS = Set.of("on_screen", "use_screen", "open_screen", "work_canvas", "read_cards", "work_card", "act_on_screen", "ready_button", "walk_through",
            "write_down", "ask_agent", "stop_agent", "turn_off", "update_app");
    /** 도구가 어떻게 끝났는지. 여기 없는 말은 버린다. */
    static final Set<String> OUTCOMES = Set.of("ok", "failed", "moved", "there", "stayed", "held", "asks", "several", "none",
            "not-offered", "gone", "wrong-action", "no-such-option", "at-end", "might-lose", "bad-value", "repeated",
            "no-device", "several-devices", "no-choice", "not-here");
    private static final int MAX_TIMELINE_CHARS = 16_000;
    private static final Pattern SECONDS = Pattern.compile("(\\d{1,6})(?:\\.\\d+)?s");
    /** 모델이 끊기까지 이만큼 남으면 틈을 더 기다리지 않는다. */
    private static final int MOVE_BEFORE_S = 10;
    private static final int MOVE_LIMIT_MS = 10_000;
    private static final int INVALID_PAYLOAD = 1007;
    /** 다시 켜도 같다 — 설정을 바꿔야 한다. */
    private static final String REFUSED_CODE = "voice.refused";
    private static final String REFUSED = "the model refused the connection";

    final WebSocketSession screen;
    final ScheduledExecutorService timers;
    final long openedAt = System.nanoTime();
    volatile ScheduledFuture<?> waitingForStart;
    private String person;
    private String model;
    private BiFunction<String, GeminiLive.Listener, CompletableFuture<GeminiLive>> opener;
    private Leg leg;
    private boolean started;
    private boolean over;
    private long tokens;
    private VoicePitch pitch = new VoicePitch();
    private final StringBuilder timeline = new StringBuilder();

    private String handle = "";
    /** {@link #handle} 이 지금까지의 대화를 다 담고 있다. */
    private boolean fresh;
    /** 지금 연결이 준 {@link #handle} 이다. 아니면 그 연결이 이어받은 것이다. */
    private boolean handleIsOwn;
    /** 모델과 오간 것이 있다. 없으면 이을 값이 없어도 처음 준 것만으로 새로 열어 잃는 것이 없다. */
    private boolean begun;
    private boolean leaving;
    private boolean moving;
    private long movingSince;
    private ScheduledFuture<?> latest;
    private final List<Consumer<GeminiLive>> held = new ArrayList<>();
    private boolean personSpeaks;
    private boolean modelSpeaks;
    /** 화면이 아직 답하지 않은 도구. */
    private final Set<String> calls = new LinkedHashSet<>();

    VoiceConversation(WebSocketSession raw, ScheduledExecutorService timers) {
        this.screen = new ConcurrentWebSocketSessionDecorator(raw, SEND_TIME_LIMIT_MS, SEND_BUFFER_LIMIT_BYTES);
        this.timers = timers;
    }

    /** @param opener 이을 값(새 대화면 빈 글)과 들을 쪽을 받아 모델의 연결을 연다 */
    boolean start(String person, String model, BiFunction<String, GeminiLive.Listener, CompletableFuture<GeminiLive>> opener) {
        synchronized (this) {
            if (started) {
                return false;
            }
            started = true;
            this.person = person;
            this.model = model;
            this.opener = opener;
        }
        Leg first = new Leg(false);
        opener.apply("", first).whenComplete((live, failure) -> {
            if (failure == null) {
                opened(first, live);
                return;
            }
            String why = line(String.valueOf(failure.getCause() == null ? failure.getMessage()
                    : failure.getCause().getMessage()));
            log.warn("[voice] the model could not be reached: {}", why);
            boolean refused = failure.getCause() instanceof GeminiLive.NotOpened no && no.refused();
            refuse(refused ? REFUSED_CODE : "voice.failed", refused ? REFUSED : "the model could not be reached");
        });
        return true;
    }

    // 모델이 열리기 전에 사람이 떠났으면 열린 것을 바로 닫는다.
    private void opened(Leg first, GeminiLive live) {
        synchronized (this) {
            first.live = live;
            leg = first;
            if (over) {
                live.close();
                return;
            }
        }
        live.begin();
    }

    synchronized boolean isOpen() {
        return !over && leg != null;
    }

    /** 화면이 보낸 것을 모델에게 준다. */
    synchronized void give(Consumer<GeminiLive> what) {
        if (over || leg == null) {
            return;
        }
        begun = true;
        if (moving) {
            held.add(what);
        } else {
            what.accept(leg.live);
        }
    }

    synchronized void speechStart() {
        personSpeaks = true;
        fresh = false;
        give(GeminiLive::speechStart);
    }

    synchronized void speechEnd() {
        personSpeaks = false;
        give(GeminiLive::speechEnd);
    }

    synchronized void text(String text) {
        fresh = false;
        give(live -> live.text(text));
    }

    // 옮기며 버린 도구의 답은 새 연결이 모르는 것이라 주지 않는다.
    synchronized void toolResult(String id, String name, JsonNode result, GeminiLive.Scheduling when) {
        if (calls.remove(id) && !moving) {
            fresh = false;
            give(live -> live.toolResult(id, name, result, when));
        }
    }

    private void moveWhenQuiet() {
        synchronized (this) {
            // 옮겨 온 연결은 새 값이 올 때까지 끝나기 직전에만 옮긴다 — 열자마자 떠난다고 하는 모델을 쉬지 않고 다시 열지 않게.
            boolean losesNothing = fresh || !begun && !leg.goesOn;
            if (!leaving || !losesNothing || personSpeaks || modelSpeaks || !calls.isEmpty()) {
                return;
            }
        }
        move();
    }

    private void move() {
        String from;
        Leg next = new Leg(true);
        synchronized (this) {
            if (over || moving || !canGoOn()) {
                return;
            }
            moving = true;
            movingSince = System.nanoTime();
            from = handle;
            // 이 뒤에 시작한 말은 그 시작까지 모아 둔 것에 있다.
            next.personWasSpeaking = personSpeaks && !fresh;
        }
        opener.apply(from, next).whenComplete((live, failure) -> {
            if (failure == null) {
                movedTo(next, live);
            } else {
                stay();
            }
        });
    }

    private boolean canGoOn() {
        return !handle.isEmpty() || !begun;
    }

    private void movedTo(Leg next, GeminiLive live) {
        Leg old;
        List<String> lost;
        boolean cutOff;
        synchronized (this) {
            next.live = live;
            if (over) {
                live.close();
                return;
            }
            old = leg;
            leg = next;
            // 모델은 말이 오간 뒤에야 새 값을 준다. 그때까지는 이어받은 값이 다음 연결도 잇는다.
            handleIsOwn = false;
            fresh = false;
            leaving = false;
            if (latest != null) {
                latest.cancel(false);
                latest = null;
            }
            lost = List.copyOf(calls);
            calls.clear();
            cutOff = modelSpeaks;
            modelSpeaks = false;
            spoke();
        }
        old.live.close();
        if (!lost.isEmpty()) {
            cancelled(lost);
        }
        if (cutOff) {
            send(op("turnEnd"));
        }
        live.begin();
        timers.schedule(() -> {
            if (current(next) && !next.ready) {
                next.closed(WebSocket.NORMAL_CLOSURE, "the model did not take the conversation up again");
            }
        }, MOVE_LIMIT_MS, TimeUnit.MILLISECONDS);
    }

    /** 새 연결이 서지 않았다 — 있던 것이 살아 있는 동안은 그것으로 간다. */
    private void stay() {
        Leg old;
        synchronized (this) {
            moving = false;
            old = leg;
            if (old.gone == null) {
                List<Consumer<GeminiLive>> waited = List.copyOf(held);
                held.clear();
                waited.forEach(this::give);
                return;
            }
        }
        closedFor("voice.closed", old.gone);
    }

    private synchronized boolean current(Leg which) {
        return !over && which == leg;
    }

    /** @param tool 돈 도구의 이름, 도구의 일이 아니면 빈 글. @param why 답하지 않은 까닭, 그런 일이 아니면 빈 글 */
    synchronized void note(String what, long ms, String tool, String outcome, String why) {
        if (HAPPENINGS.contains(what)) {
            String known = WHYS.contains(why) ? why + " " : "";
            happened(what + (ms > 0 || !tool.isEmpty() || !known.isEmpty()
                    ? "(" + stepped(tool, outcome) + known + ms + "ms)" : ""));
        }
    }

    private static String stepped(String tool, String outcome) {
        if (tool.isEmpty()) {
            return "";
        }
        return (TOOLS.contains(tool) ? tool : "app") + " " + (OUTCOMES.contains(outcome) ? outcome + " " : "");
    }

    synchronized String timeline() {
        return timeline.toString();
    }

    private void happened(String what) {
        if (timeline.length() <= MAX_TIMELINE_CHARS) {
            timeline.append(timeline.isEmpty() ? "" : " ").append(String.format(Locale.ROOT, "%.1f:%s",
                    (System.nanoTime() - openedAt) / 1e9, what));
        }
    }

    private void spoke() {
        VoicePitch.Range range = pitch.range();
        pitch = new VoicePitch();
        if (range != null) {
            happened("voice(" + range.hz() + "Hz " + range.low() + "-" + range.high() + ")");
        }
    }

    void send(ObjectNode frame) {
        send(new TextMessage(frame.toString()));
    }

    private void send(WebSocketMessage<?> message) {
        try {
            screen.sendMessage(message);
        } catch (IOException | RuntimeException e) {
            end(CloseStatus.SERVER_ERROR);
        }
    }

    private void cancelled(List<String> ids) {
        ObjectNode frame = op("toolCancelled");
        ids.forEach(frame.putArray("ids")::add);
        send(frame);
    }

    /** @param message 부른 쪽의 개발자가 읽을 말. 모델이나 중계가 한 말을 넣지 않는다 */
    void refuse(String code, String message) {
        log.info("[voice] refused {}: {}", code, message);
        send(error(code, message));
        end(CloseStatus.POLICY_VIOLATION);
    }

    private void closedFor(String code, String why) {
        log.info("[voice] the model closed {}", why);
        send(error(code, REFUSED_CODE.equals(code) ? REFUSED : "the model ended the connection"));
        end(CloseStatus.NORMAL);
    }

    void end(CloseStatus status) {
        GeminiLive toClose;
        synchronized (this) {
            if (over) {
                return;
            }
            over = true;
            toClose = leg == null ? null : leg.live;
            held.clear();
            if (latest != null) {
                latest.cancel(false);
            }
        }
        if (waitingForStart != null) {
            waitingForStart.cancel(false);
        }
        if (toClose != null) {
            toClose.close();
        }
        try {
            screen.close(status);
        } catch (IOException e) {
            // 이미 닫혔다.
        }
        if (person != null) {
            log.info("[voice] ended person={} model={} seconds={} tokens={} closed={} timeline=[{}]", person, model,
                    TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - openedAt), tokens, closedBy(status), timeline);
        }
    }

    private static String closedBy(CloseStatus status) {
        String why = status.getReason();
        return status.getCode() + (why != null && SCREEN_SIDE.matcher(why).matches() ? "(" + why + ")" : "");
    }

    /** 모델과의 연결 하나. 옮긴 뒤에 옛 연결에서 오는 것은 버린다. */
    private final class Leg implements GeminiLive.Listener {
        private final boolean goesOn;
        private volatile GeminiLive live;
        private volatile boolean ready;
        private boolean personWasSpeaking;
        /** 이 차례에 모델이 말하거나 도구를 불렀거나, 사람이 끼어들어 그만뒀다. */
        private boolean gave;
        private String endsFor = "";
        /** 끊긴 까닭, 살아 있으면 null. */
        private volatile String gone;

        Leg(boolean goesOn) {
            this.goesOn = goesOn;
        }

        @Override
        public void ready() {
            ready = true;
            if (!goesOn) {
                send(op("ready").put("inputRate", GeminiLive.INPUT_RATE).put("outputRate", GeminiLive.OUTPUT_RATE)
                        .put("notes", true));
                return;
            }
            synchronized (VoiceConversation.this) {
                if (!current(this)) {
                    return;
                }
                moving = false;
                happened("moved(" + TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - movingSince) + "ms)");
                if (personWasSpeaking) {
                    live.speechStart();
                }
                List<Consumer<GeminiLive>> waited = List.copyOf(held);
                held.clear();
                waited.forEach(VoiceConversation.this::give);
            }
        }

        private boolean speaks() {
            synchronized (VoiceConversation.this) {
                if (!current(this)) {
                    return false;
                }
                begun = true;
                modelSpeaks = true;
                gave = true;
                fresh = false;
                return true;
            }
        }

        @Override
        public void audio(byte[] pcm) {
            if (speaks()) {
                send(new BinaryMessage(pcm));
                synchronized (VoiceConversation.this) {
                    pitch.hear(pcm);
                }
            }
        }

        @Override
        public void heard(String text) {
            if (current(this)) {
                send(op("heard").put("text", text));
            }
        }

        @Override
        public void said(String text) {
            if (speaks()) {
                send(op("said").put("text", text));
            }
        }

        @Override
        public void toolCalls(List<GeminiLive.ToolCall> asked) {
            if (!speaks()) {
                return;
            }
            synchronized (VoiceConversation.this) {
                asked.forEach(call -> calls.add(call.id()));
            }
            for (GeminiLive.ToolCall call : asked) {
                ObjectNode frame = op("toolCall").put("id", call.id()).put("name", call.name());
                frame.set("args", call.args().isObject() ? call.args() : JsonMappers.DEFAULT.createObjectNode());
                send(frame);
            }
        }

        @Override
        public void toolCallsCancelled(List<String> ids) {
            synchronized (VoiceConversation.this) {
                if (!current(this)) {
                    return;
                }
                ids.forEach(calls::remove);
            }
            cancelled(ids);
        }

        @Override
        public void interrupted() {
            synchronized (VoiceConversation.this) {
                gave = true;
            }
            if (current(this)) {
                send(op("interrupted"));
            }
        }

        @Override
        public void turnEndsFor(String reason) {
            synchronized (VoiceConversation.this) {
                endsFor = REASON.matcher(reason).matches() ? reason : "";
            }
        }

        @Override
        public void turnEnd() {
            synchronized (VoiceConversation.this) {
                if (!current(this)) {
                    return;
                }
                modelSpeaks = false;
                spoke();
                if (!gave) {
                    happened("emptyTurn" + (endsFor.isEmpty() ? "" : "(" + endsFor + ")"));
                }
                gave = false;
                endsFor = "";
            }
            send(op("turnEnd"));
            moveWhenQuiet();
        }

        @Override
        public void resumable(String given) {
            synchronized (VoiceConversation.this) {
                if (!current(this)) {
                    return;
                }
                handle = given;
                handleIsOwn = true;
                fresh = true;
            }
            moveWhenQuiet();
        }

        @Override
        public void goAway(String timeLeft) {
            synchronized (VoiceConversation.this) {
                if (!current(this)) {
                    return;
                }
                leaving = true;
                // 틈이 끝내 나지 않으면 말하는 가운데라도 옮긴다.
                latest = timers.schedule(VoiceConversation.this::move, Math.max(0, secondsOf(timeLeft) - MOVE_BEFORE_S),
                        TimeUnit.SECONDS);
            }
            moveWhenQuiet();
        }

        @Override
        public void usage(int prompt, int response, int total) {
            synchronized (VoiceConversation.this) {
                if (!current(this)) {
                    return;
                }
                tokens += total;
            }
            send(op("usage").put("prompt", prompt).put("response", response).put("total", total));
        }

        @Override
        public void closed(int code, String reason) {
            String why = code + (reason.isBlank() ? "" : " " + line(reason));
            boolean goOn;
            boolean refused;
            synchronized (VoiceConversation.this) {
                if (over || leg != null && leg != this) {
                    return;
                }
                gone = why;
                if (moving && ready) {
                    return;
                }
                // 처음 준 것을 받지 않았으면 같은 것을 다시 줘도 받지 않는다.
                refused = code == CloseStatus.POLICY_VIOLATION.getCode() || code == INVALID_PAYLOAD && !ready && !goesOn;
                goOn = ready && !refused && canGoOn()
                        // 받자마자 끊기는 연결을 같은 값으로 끝없이 다시 열지 않는다.
                        && (handleIsOwn || leaving);
            }
            if (goOn) {
                log.info("[voice] the model closed {}, going on in a new connection", why);
                move();
            } else {
                closedFor(refused ? REFUSED_CODE : "voice.closed", why);
            }
        }
    }

    // provider 는 "50s", "9.5s" 처럼 준다.
    private static long secondsOf(String timeLeft) {
        Matcher seconds = SECONDS.matcher(timeLeft);
        return seconds.matches() ? Long.parseLong(seconds.group(1)) : 0;
    }

    private static ObjectNode op(String name) {
        return JsonMappers.DEFAULT.createObjectNode().put("op", name);
    }

    private static ObjectNode error(String code, String message) {
        ObjectNode frame = op("error");
        frame.putObject("error").put("code", code).put("message", message);
        return frame;
    }

    private static String line(String reason) {
        String flat = reason.replaceAll("\\p{Cntrl}+", " ").strip();
        return flat.length() > MAX_REASON_CHARS ? flat.substring(0, MAX_REASON_CHARS) : flat;
    }
}
