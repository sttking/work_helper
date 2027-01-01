package com.daquv.quviagent.llm.gemini;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import com.daquv.quviagent.llm.common.CustomHeaders;
import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.egress.EgressTarget;
import com.daquv.quviagent.llm.egress.EndpointCandidates;
import com.daquv.quviagent.llm.egress.EndpointHealth;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.extern.slf4j.Slf4j;

/**
 * Gemini Live API 연결 하나 — 듣고 말하는 모델과의 WebSocket. API key 로 부르는 gemini provider 만 된다.
 *
 * <p>말의 시작과 끝은 모델이 듣고 정하지 않고 부르는 쪽이 알린다({@link #speechStart}·{@link #speechEnd}). 사람이 끼어든 순간 소리를 멈추는
 * 것은 그 사람의 화면이라, 두 곳이 따로 정하면 화면은 멈췄는데 모델은 계속 말한다.
 *
 * <p>thread-safe. {@link Listener} 는 한 번에 하나씩 온 차례로 불린다.
 */
@Slf4j
public final class GeminiLive implements AutoCloseable {

    public static final int INPUT_RATE = 16_000;
    public static final int OUTPUT_RATE = 24_000;

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    private static final String PUBLIC_URL = "https://generativelanguage.googleapis.com/v1beta";
    private static final String AUDIO_TYPE = "audio/pcm;rate=" + INPUT_RATE;
    private static final int MAX_MESSAGE_BYTES = 16 * 1024 * 1024;
    // 100ms 조각이면 30초 — 이만큼 밀린 연결은 살아 있어도 대화가 아니다.
    private static final int MAX_WAITING_SENDS = 300;

    /** @param parameters JSON Schema. null 이면 인자가 없다 */
    public record Tool(String name, String description, JsonNode parameters) {
    }

    /**
     * @param instructions 비면 싣지 않는다
     * @param voice        모델이 가진 목소리의 이름, null 이면 모델의 기본
     * @param keepsTalking 사람의 말이 시작돼도 모델이 하던 말을 끝까지 만든다. 아니면 거기서 그만둔다
     * @param language     말할 언어의 BCP-47 이름, 비면 싣지 않는다
     * @param resume       {@link Listener#resumable} 이 준 값이면 그 대화를 잇고, 빈 글이면 새 대화를 열되 이을 값을 받는다. null 이면 받지 않는다
     */
    public record Setup(String instructions, String voice, List<Tool> tools, boolean keepsTalking, String language,
                        String resume) {

        public Setup(String instructions, String voice, List<Tool> tools, boolean keepsTalking, String language) {
            this(instructions, voice, tools, keepsTalking, language, null);
        }

        public Setup(String instructions, String voice, List<Tool> tools) {
            this(instructions, voice, tools, false, null, null);
        }
    }

    public record ToolCall(String id, String name, JsonNode args) {
    }

    /** 연결 자체가 서지 않았다. 글은 provider 나 중계가 한 말이다. */
    public static final class NotOpened extends IOException {

        private final boolean refused;

        NotOpened(String message, boolean refused) {
            super(message);
            this.refused = refused;
        }

        /** 서버가 거절했다 — 같은 설정으로 다시 열어도 같은 답이 온다. */
        public boolean refused() {
            return refused;
        }
    }

    /** 도구의 결과를 모델이 언제 말에 쓰는가. */
    public enum Scheduling { SILENT, WHEN_IDLE, INTERRUPT }

    public interface Listener {

        void ready();

        /** 16-bit little-endian mono PCM, {@link #OUTPUT_RATE}. */
        void audio(byte[] pcm);

        /** 사람의 말을 받아쓴 조각. */
        void heard(String text);

        /** 모델이 한 말의 조각 — 소리와 나란히 오지 않고 앞설 수 있다. */
        void said(String text);

        void toolCalls(List<ToolCall> calls);

        void toolCallsCancelled(List<String> ids);

        /** 사람이 끼어들어 모델이 하던 말을 그만뒀다. */
        void interrupted();

        void turnEnd();

        /** {@link #turnEnd} 바로 앞에, 모델이 차례를 끝낸 까닭을 줄 때만. @param reason provider 의 이름 그대로 */
        default void turnEndsFor(String reason) {
        }

        /** 모델이 곧 연결을 끊는다. @param timeLeft provider 가 준 글, 없으면 빈 글 */
        void goAway(String timeLeft);

        /** 여기까지의 대화를 다른 연결에서 잇는 값. 모델이 말하거나 도구를 기다리는 동안에는 오지 않는다. */
        default void resumable(String handle) {
        }

        void usage(int prompt, int response, int total);

        /** 마지막으로 한 번 불린다. @param reason 끊은 쪽의 말, 없으면 빈 글 */
        void closed(int code, String reason);
    }

    private final Listener listener;
    private final AtomicBoolean closed = new AtomicBoolean();
    private final AtomicInteger waiting = new AtomicInteger();
    private volatile WebSocket socket;
    // JDK 의 WebSocket 은 앞의 보내기가 끝나야 다음을 받는다.
    private CompletableFuture<?> sent = CompletableFuture.completedFuture(null);

    private final String setup;

    private GeminiLive(String setup, Listener listener) {
        this.setup = setup;
        this.listener = listener;
    }

    /** 이 연결로 실시간 음성을 열 수 있는가. */
    public static boolean supports(LlmConfig config) {
        return config != null && "gemini".equalsIgnoreCase(config.getModelType())
                && config.getAuthType() == LlmConfig.AuthType.API_KEY
                && config.getApiKey() != null && !config.getApiKey().isEmpty();
    }

    /**
     * 연결만 연다. 그 다음 {@link #begin} 을 부른다.
     *
     * @return 연결 자체가 서지 않으면 {@link NotOpened} 로 끝난다
     */
    public static CompletableFuture<GeminiLive> open(LlmConfig config, Setup setup, LlmHttpTransport transport,
                                                     Listener listener) {
        GeminiLive live = new GeminiLive(setupMessage(config.getModelName(), setup).toString(), listener);
        List<String> listed = EndpointCandidates.parse(config.getUrlSpec());
        List<String> candidates = listed.isEmpty() ? List.of(PUBLIC_URL) : listed;
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put(GeminiHttpDelegate.API_KEY_HEADER, config.getApiKey());
        CustomHeaders.apply(headers, config);
        WebSocket.Builder builder = transport.clientFor(HttpClient.Version.HTTP_1_1, CONNECT_TIMEOUT, false)
                .newWebSocketBuilder().connectTimeout(CONNECT_TIMEOUT);
        headers.forEach(builder::header);
        EndpointHealth.shared().declare(candidates, EgressTarget.PUBLIC);
        return connect(builder, EndpointHealth.shared().order(candidates), 0, live).handle((socket, failure) -> {
            if (failure != null) {
                throw new CompletionException(new NotOpened(refusalOf(failure), isRefusal(failure)));
            }
            live.socket = socket;
            return live;
        });
    }

    // 서버에 닿지 못한 연결만 다음 후보로 간다 — 거절은 서버가 한 답이라 그대로 끝난다.
    private static CompletableFuture<WebSocket> connect(WebSocket.Builder builder, List<String> targets, int at,
                                                        GeminiLive live) {
        String target = targets.get(at);
        return builder.buildAsync(URI.create(GeminiUrls.live(target)), live.new Incoming())
                .whenComplete((socket, failure) -> observe(target, failure))
                .exceptionallyCompose(failure -> {
                    if (at + 1 >= targets.size() || !EndpointHealth.isUnreachable(failure)) {
                        return CompletableFuture.failedFuture(failure);
                    }
                    log.warn("LLM 서버에 닿지 못해 다음 후보로 연결한다 - {} → {}",
                            EndpointCandidates.originOf(target), EndpointCandidates.originOf(targets.get(at + 1)));
                    return connect(builder, targets, at + 1, live);
                });
    }

    private static void observe(String target, Throwable failure) {
        if (failure == null) {
            EndpointHealth.shared().reportSuccess(target);
        } else if (causeOf(failure) instanceof WebSocketHandshakeException refused) {
            EndpointHealth.shared().observeStatus(target, refused.getResponse().statusCode());
        } else {
            EndpointHealth.shared().observeFailure(target, failure);
        }
    }

    /** setup 을 보낸다. 모델이 받아들이면 {@link Listener#ready} 가, 거절하면 {@link Listener#closed} 가 온다. */
    public void begin() {
        send(setup);
    }

    private static String refusalOf(Throwable failure) {
        Throwable cause = causeOf(failure);
        if (cause instanceof WebSocketHandshakeException refused) {
            String why = refused.getResponse().headers().firstValue("X-QAP-Reject").map(r -> " " + r).orElse("");
            return "HTTP " + refused.getResponse().statusCode() + why;
        }
        return cause.getClass().getSimpleName();
    }

    // 408·425·429 는 나중에 다시 오라는 답이다.
    private static boolean isRefusal(Throwable failure) {
        return causeOf(failure) instanceof WebSocketHandshakeException refused
                && refused.getResponse().statusCode() / 100 == 4
                && !Set.of(408, 425, 429).contains(refused.getResponse().statusCode());
    }

    private static Throwable causeOf(Throwable failure) {
        return failure instanceof CompletionException && failure.getCause() != null ? failure.getCause() : failure;
    }

    private static ObjectNode setupMessage(String model, Setup setup) {
        ObjectNode message = JsonMappers.DEFAULT.createObjectNode();
        ObjectNode body = message.putObject("setup");
        body.put("model", GeminiUrls.modelPath(model));
        ObjectNode generation = body.putObject("generationConfig");
        generation.putArray("responseModalities").add("AUDIO");
        if (setup.voice() != null) {
            generation.withObject("/speechConfig").putObject("voiceConfig").putObject("prebuiltVoiceConfig")
                    .put("voiceName", setup.voice());
        }
        if (setup.language() != null && !setup.language().isBlank()) {
            generation.withObject("/speechConfig").put("languageCode", setup.language());
        }
        if (setup.instructions() != null && !setup.instructions().isBlank()) {
            body.putObject("systemInstruction").putArray("parts").addObject().put("text", setup.instructions());
        }
        if (!setup.tools().isEmpty()) {
            var declarations = body.putArray("tools").addObject().putArray("functionDeclarations");
            for (Tool tool : setup.tools()) {
                ObjectNode declaration = declarations.addObject().put("name", tool.name())
                        .put("description", tool.description());
                if (tool.parameters() != null) {
                    declaration.set("parametersJsonSchema", tool.parameters());
                }
            }
        }
        ObjectNode input = body.putObject("realtimeInputConfig");
        input.putObject("automaticActivityDetection").put("disabled", true);
        if (setup.keepsTalking()) {
            input.put("activityHandling", "NO_INTERRUPTION");
        }
        body.putObject("inputAudioTranscription");
        body.putObject("outputAudioTranscription");
        // 소리만 15분이면 맥락이 차 연결이 끝난다 — 오래된 것부터 덜어 낸다.
        body.putObject("contextWindowCompression").putObject("slidingWindow");
        if (setup.resume() != null) {
            ObjectNode resumption = body.putObject("sessionResumption");
            if (!setup.resume().isEmpty()) {
                resumption.put("handle", setup.resume());
            }
        }
        return message;
    }

    /** @param pcm 16-bit little-endian mono PCM, {@link #INPUT_RATE} */
    public void audio(byte[] pcm) {
        ObjectNode message = JsonMappers.DEFAULT.createObjectNode();
        message.putObject("realtimeInput").putObject("audio").put("mimeType", AUDIO_TYPE)
                .put("data", Base64.getEncoder().encodeToString(pcm));
        send(message.toString());
    }

    public void speechStart() {
        send("{\"realtimeInput\":{\"activityStart\":{}}}");
    }

    public void speechEnd() {
        send("{\"realtimeInput\":{\"activityEnd\":{}}}");
    }

    /** 사람의 말 차례로 글을 넣고 답하게 한다. 모델이 하던 말은 끊긴다. */
    public void text(String text) {
        ObjectNode message = JsonMappers.DEFAULT.createObjectNode();
        ObjectNode content = message.putObject("clientContent");
        content.putArray("turns").addObject().put("role", "user").putArray("parts").addObject().put("text", text);
        content.put("turnComplete", true);
        send(message.toString());
    }

    /** @param scheduling null 이면 모델의 기본 */
    public void toolResult(String id, String name, JsonNode result, Scheduling scheduling) {
        ObjectNode message = JsonMappers.DEFAULT.createObjectNode();
        ObjectNode response = message.putObject("toolResponse").putArray("functionResponses").addObject()
                .put("id", id).put("name", name);
        if (scheduling != null) {
            response.put("scheduling", scheduling.name());
        }
        // 규격이 객체만 받는다.
        response.set("response", result != null && result.isObject() ? result
                : JsonMappers.DEFAULT.createObjectNode().set("result", result));
        send(message.toString());
    }

    private void send(String text) {
        synchronized (this) {
            WebSocket to = socket;
            if (to == null || closed.get()) {
                return;
            }
            if (waiting.incrementAndGet() <= MAX_WAITING_SENDS) {
                sent = sent.handle((ok, failed) -> null).thenCompose(ignored -> to.sendText(text, true))
                        .whenComplete((ok, failed) -> {
                            waiting.decrementAndGet();
                            if (failed != null) {
                                end(WebSocket.NORMAL_CLOSURE, "the model's connection was lost");
                            }
                        });
                return;
            }
        }
        end(WebSocket.NORMAL_CLOSURE, "the model did not keep up");
    }

    @Override
    public void close() {
        end(WebSocket.NORMAL_CLOSURE, "");
    }

    private void end(int code, String reason) {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        WebSocket open = socket;
        if (open != null) {
            if (open.isOutputClosed()) {
                open.abort();
            } else {
                open.sendClose(WebSocket.NORMAL_CLOSURE, "").orTimeout(5, TimeUnit.SECONDS)
                        .whenComplete((ok, failed) -> open.abort());
            }
        }
        listener.closed(code, reason == null ? "" : reason);
    }

    private final class Incoming implements WebSocket.Listener {

        private final ByteArrayOutputStream partial = new ByteArrayOutputStream();

        @Override
        public CompletionStage<?> onText(WebSocket from, CharSequence data, boolean last) {
            return collect(from, data.toString().getBytes(StandardCharsets.UTF_8), last);
        }

        // Gemini 는 JSON 을 binary frame 으로 보낸다.
        @Override
        public CompletionStage<?> onBinary(WebSocket from, ByteBuffer data, boolean last) {
            byte[] piece = new byte[data.remaining()];
            data.get(piece);
            return collect(from, piece, last);
        }

        private CompletionStage<?> collect(WebSocket from, byte[] piece, boolean last) {
            partial.write(piece, 0, piece.length);
            if (partial.size() > MAX_MESSAGE_BYTES) {
                end(WebSocket.NORMAL_CLOSURE, "the model's message is over the limit");
                return null;
            }
            if (last) {
                byte[] whole = partial.toByteArray();
                partial.reset();
                try {
                    read(JsonMappers.DEFAULT.readTree(whole));
                } catch (IOException e) {
                    end(WebSocket.NORMAL_CLOSURE, "the model's message could not be read");
                    return null;
                }
            }
            from.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket from, int code, String reason) {
            end(code, reason);
            return null;
        }

        @Override
        public void onError(WebSocket from, Throwable error) {
            end(WebSocket.NORMAL_CLOSURE, "the model's connection was lost");
        }
    }

    private void read(JsonNode message) {
        if (closed.get()) {
            return;
        }
        if (message.has("setupComplete")) {
            listener.ready();
        }
        JsonNode content = message.path("serverContent");
        // 끊긴 말의 소리가 같은 메시지에 실려 와도 재생되지 않게 먼저 알린다.
        if (content.path("interrupted").asBoolean()) {
            listener.interrupted();
        }
        textOf(content.path("inputTranscription")).ifPresent(listener::heard);
        textOf(content.path("outputTranscription")).ifPresent(listener::said);
        for (JsonNode part : content.path("modelTurn").path("parts")) {
            JsonNode sound = part.path("inlineData");
            if (sound.path("mimeType").asText("").startsWith("audio/pcm")) {
                listener.audio(Base64.getDecoder().decode(sound.path("data").asText("")));
            }
        }
        if (message.path("toolCall").path("functionCalls").isArray()) {
            List<ToolCall> calls = new ArrayList<>();
            for (JsonNode call : message.path("toolCall").path("functionCalls")) {
                calls.add(new ToolCall(call.path("id").asText(""), call.path("name").asText(""), call.path("args")));
            }
            listener.toolCalls(calls);
        }
        if (message.path("toolCallCancellation").path("ids").isArray()) {
            List<String> ids = new ArrayList<>();
            message.path("toolCallCancellation").path("ids").forEach(id -> ids.add(id.asText()));
            listener.toolCallsCancelled(ids);
        }
        JsonNode usage = message.path("usageMetadata");
        if (usage.isObject()) {
            listener.usage(usage.path("promptTokenCount").asInt(),
                    usage.path("responseTokenCount").asInt(usage.path("candidatesTokenCount").asInt()),
                    usage.path("totalTokenCount").asInt());
        }
        if (content.path("turnComplete").asBoolean()) {
            String reason = content.path("turnCompleteReason").asText("");
            if (!reason.isEmpty()) {
                listener.turnEndsFor(reason);
            }
            listener.turnEnd();
        }
        JsonNode resumption = message.path("sessionResumptionUpdate");
        if (resumption.path("resumable").asBoolean() && !resumption.path("newHandle").asText("").isEmpty()) {
            listener.resumable(resumption.path("newHandle").asText());
        }
        if (message.has("goAway")) {
            listener.goAway(message.path("goAway").path("timeLeft").asText(""));
        }
    }

    private static Optional<String> textOf(JsonNode transcription) {
        String text = transcription.path("text").asText("");
        return text.isEmpty() ? Optional.empty() : Optional.of(text);
    }
}
