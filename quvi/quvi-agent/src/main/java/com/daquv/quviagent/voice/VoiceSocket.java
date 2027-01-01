package com.daquv.quviagent.voice;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.regex.Pattern;

import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.AbstractWebSocketHandler;

import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.llm.gemini.GeminiLive;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

import jakarta.annotation.PreDestroy;

/**
 * 화면과 실시간 음성 모델을 잇는 연결 하나. binary frame 은 소리(PCM), text frame 은 {@code op} 를 가진 JSON 이다. 첫 frame 이
 * {@code start} — 누구인지, 지시문, 화면이 스스로 해 줄 도구를 싣는다. 도구를 부르는 것은 화면이고, 여기서는 아무 도구도 돌지 않는다.
 *
 * <p>계약: 말의 시작과 끝은 화면이 알린다. 소리는 어디에도 저장하지 않고, 말의 글은 로그에 남기지 않는다. 대화에 남을 글은 화면이 따로
 * 보낸다({@code SessionService.keepVoiceTalk}). 여기서 남기는 것은 시간·모델·token 수와, 무엇이 언제
 * 일어났는지({@link VoiceConversation#HAPPENINGS} 의 이름만), 모델이 말한 차례마다 그 소리의 높이다 — 목소리가 도중에 바뀌었는지는
 * 이것으로만 안다.
 */
class VoiceSocket extends AbstractWebSocketHandler {

    static final String PATH = "/api/voice";
    private static final int MAX_TEXT_FRAME_CHARS = 256 * 1024;
    // 16kHz 16-bit 로 2초.
    private static final int MAX_SOUND_FRAME_BYTES = 64 * 1024;
    private static final int MAX_TOOLS = 128;
    private static final Pattern TOOL_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_.-]{0,63}");
    private static final String CONVERSATION = "quring.voice.conversation";

    private final IdentityVerifier identity;
    private final VoiceService voice;
    private final Function<PersonKey, String> chosenVoice;
    private final long startMs;
    private final ScheduledExecutorService timers = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "voice-start");
        t.setDaemon(true);
        return t;
    });

    /** @param chosenVoice 그 사람이 고른 목소리, 고르지 않았으면 null. @param startMs 이 안에 {@code start} 가 없으면 닫는다 */
    VoiceSocket(IdentityVerifier identity, VoiceService voice, Function<PersonKey, String> chosenVoice, long startMs) {
        this.identity = identity;
        this.voice = voice;
        this.chosenVoice = chosenVoice;
        this.startMs = startMs;
    }

    @PreDestroy
    void stop() {
        timers.shutdownNow();
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession raw) {
        raw.setTextMessageSizeLimit(MAX_TEXT_FRAME_CHARS);
        raw.setBinaryMessageSizeLimit(MAX_SOUND_FRAME_BYTES);
        VoiceConversation conversation = new VoiceConversation(raw, timers);
        raw.getAttributes().put(CONVERSATION, conversation);
        conversation.waitingForStart = timers.schedule(() -> conversation.end(CloseStatus.POLICY_VIOLATION), startMs,
                TimeUnit.MILLISECONDS);
    }

    @Override
    protected void handleBinaryMessage(WebSocketSession raw, BinaryMessage message) {
        byte[] pcm = new byte[message.getPayload().remaining()];
        message.getPayload().get(pcm);
        of(raw).give(live -> live.audio(pcm));
    }

    @Override
    protected void handleTextMessage(WebSocketSession raw, TextMessage message) {
        VoiceConversation conversation = of(raw);
        JsonNode frame;
        try {
            frame = JsonMappers.DEFAULT.readTree(message.getPayload());
        } catch (IOException e) {
            conversation.refuse("request.invalid", "frame is not JSON");
            return;
        }
        String op = frame.path("op").asText("");
        if ("start".equals(op)) {
            start(conversation, frame);
            return;
        }
        if (!conversation.isOpen()) {
            conversation.refuse("request.invalid", "the connection is not started");
            return;
        }
        switch (op) {
            case "speechStart" -> conversation.speechStart();
            case "speechEnd" -> conversation.speechEnd();
            case "text" -> conversation.text(frame.path("text").asText(""));
            case "toolResult" -> conversation.toolResult(frame.path("id").asText(""), frame.path("name").asText(""),
                    frame.get("result"), schedulingOf(frame.path("when").asText("")).orElse(null));
            case "note" -> conversation.note(frame.path("what").asText(""), frame.path("ms").asLong(),
                    frame.path("tool").asText(""), frame.path("outcome").asText(""), frame.path("why").asText(""));
            default -> conversation.refuse("request.invalid", "unknown op");
        }
    }

    private static Optional<GeminiLive.Scheduling> schedulingOf(String when) {
        return switch (when) {
            case "silent" -> Optional.of(GeminiLive.Scheduling.SILENT);
            case "idle" -> Optional.of(GeminiLive.Scheduling.WHEN_IDLE);
            case "now" -> Optional.of(GeminiLive.Scheduling.INTERRUPT);
            default -> Optional.empty();
        };
    }

    private void start(VoiceConversation conversation, JsonNode frame) {
        Optional<PersonKey> person = identity.verify("Bearer " + frame.path("token").asText(""));
        if (person.isEmpty()) {
            conversation.refuse("auth.required", "identity token required");
            return;
        }
        // 옮겨 가도 같은 provider·모델·목소리다 — 그 사이 설정이 바뀌어도. 이을 값은 그것을 준 provider 만 안다.
        VoiceService held = voice.held();
        if (!held.available()) {
            conversation.refuse("voice.unavailable", "no voice model in this deployment");
            return;
        }
        List<GeminiLive.Tool> tools = new ArrayList<>();
        for (JsonNode tool : frame.path("tools")) {
            String name = tool.path("name").asText("");
            if (!TOOL_NAME.matcher(name).matches() || tools.size() >= MAX_TOOLS) {
                conversation.refuse("request.invalid", "tools has a bad name or too many entries");
                return;
            }
            tools.add(new GeminiLive.Tool(name, tool.path("description").asText(""),
                    tool.path("parameters").isObject() ? tool.get("parameters") : null));
        }
        String name = frame.path("voice").asText("");
        String instructions = frame.path("instructions").asText("");
        String model = held.modelName();
        String spoken = held.voiceOr(name.isBlank() ? chosenVoice.apply(person.get()) : name);
        conversation.waitingForStart.cancel(false);
        if (!conversation.start(person.get().ownerId(), model, (handle, listener) -> held.open(model,
                new GeminiLive.Setup(instructions, spoken, tools, false, null, handle), listener))) {
            conversation.refuse("request.invalid", "already started");
        }
    }

    @Override
    public void handleTransportError(WebSocketSession raw, Throwable error) {
        of(raw).end(CloseStatus.SERVER_ERROR);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession raw, CloseStatus status) {
        of(raw).end(status);
    }

    private static VoiceConversation of(WebSocketSession raw) {
        return (VoiceConversation) raw.getAttributes().get(CONVERSATION);
    }
}
