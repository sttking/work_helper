package com.daquv.quviagent.voice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.DispatcherServletAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.ServletWebServerFactoryAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.WebMvcAutoConfiguration;
import org.springframework.boot.autoconfigure.websocket.servlet.WebSocketServletAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.handler.AbstractWebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.daquv.quviagent.fixture.RefusingPort;
import com.daquv.quviagent.identity.TestPeople;
import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.gemini.GeminiLive;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * boundary — a screen's voice socket ({@code /api/voice}) is joined to the Gemini Live socket of the default model's provider: the
 * stored key goes to the model only, the model that is called is the one the setting names, when speech starts and ends is what the
 * screen says, sound goes both ways as raw PCM, a tool the model calls is handed to the screen, why the model ended or refused it
 * reaches the screen as a code and the log in the model's own words, and a trial of a model says the same without a screen. A person who is not signed in, and a deployment with no voice model, get no model connection.
 *
 * Rule: AGH-I46
 */
class VoiceSocketTest {

    private static final String KEY = "stored-key-1";
    private static final String TOKEN = "https://idp.example/realm|ada";

    /** Google's end: it keeps what it got and says what it is told to, as JSON in binary frames. */
    private static final class FakeModel extends AbstractWebSocketHandler {
        final BlockingQueue<JsonNode> got = new LinkedBlockingQueue<>();
        final BlockingQueue<String> keys = new LinkedBlockingQueue<>();
        final BlockingQueue<Integer> closed = new LinkedBlockingQueue<>();
        private volatile WebSocketSession open;
        /** A connection to the model is accepted only once this is open. */
        volatile CountDownLatch door = new CountDownLatch(0);
        final BlockingQueue<Boolean> knocks = new LinkedBlockingQueue<>();

        @Override
        public void afterConnectionEstablished(WebSocketSession session) {
            session.setTextMessageSizeLimit(1024 * 1024);
            keys.add(String.valueOf(session.getHandshakeHeaders().getFirst("x-goog-api-key")));
            open = session;
        }

        @Override
        protected void handleTextMessage(WebSocketSession session, TextMessage message) throws Exception {
            got.add(JsonMappers.DEFAULT.readTree(message.getPayload()));
        }

        @Override
        public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
            closed.add(status.getCode());
        }

        void say(String json) throws Exception {
            open.sendMessage(new BinaryMessage(json.getBytes(StandardCharsets.UTF_8)));
        }

        JsonNode next() throws Exception {
            JsonNode message = got.poll(5, TimeUnit.SECONDS);
            assertThat(message).as("a message to the model").isNotNull();
            return message;
        }
    }

    private static final FakeModel MODEL = new FakeModel();
    private static final AtomicReference<String> NAME = new AtomicReference<>();
    private static final AtomicReference<String> CHOSEN = new AtomicReference<>();
    private static final AtomicReference<String> URL = new AtomicReference<>();
    private static ConfigurableApplicationContext server;
    private static int port;

    @Configuration
    @EnableWebSocket
    @ImportAutoConfiguration({ServletWebServerFactoryAutoConfiguration.class, DispatcherServletAutoConfiguration.class,
            WebMvcAutoConfiguration.class, WebSocketServletAutoConfiguration.class})
    static class Server {

        @Bean
        VoiceSocket voiceSocket() {
            return new VoiceSocket(TestPeople.verifier(), new VoiceService(VoiceSocketTest::provider, () -> "", NAME::get, () -> "Voice-1",
                    new LlmHttpTransport()), person -> CHOSEN.get(), 1500);
        }

        @Bean
        WebSocketConfigurer routes(VoiceSocket socket) {
            return registry -> {
                registry.addHandler(socket, VoiceSocket.PATH);
                registry.addHandler(MODEL,
                        "/gw/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent")
                        .addInterceptors(new HandshakeInterceptor() {
                            @Override
                            public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                                           WebSocketHandler handler, Map<String, Object> attributes)
                                    throws Exception {
                                MODEL.knocks.add(true);
                                return MODEL.door.await(5, TimeUnit.SECONDS);
                            }

                            @Override
                            public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                                       WebSocketHandler handler, Exception failure) {
                            }
                        });
            };
        }
    }

    private static LlmConfig provider(String id) {
        return id.isEmpty() ? defaultModel() : null;
    }

    private static LlmConfig defaultModel() {
        return LlmConfig.builder().modelType("gemini").modelName("chat-model").url(URL.get())
                .apiKey(KEY).build();
    }

    @BeforeAll
    static void serve() {
        server = new SpringApplicationBuilder(Server.class).properties("server.port=0", "spring.main.banner-mode=off",
                "spring.config.location=optional:classpath:/none/").run();
        port = ((ServletWebServerApplicationContext) server).getWebServer().getPort();
    }

    @AfterAll
    static void stop() {
        server.close();
    }

    @BeforeEach
    void fresh() {
        NAME.set("voice-model");
        CHOSEN.set(null);
        URL.set("http://127.0.0.1:" + port + "/gw/v1beta/models/chat-model:generateContent");
        MODEL.got.clear();
        MODEL.keys.clear();
        MODEL.closed.clear();
        MODEL.knocks.clear();
        MODEL.door = new CountDownLatch(0);
    }

    /** The screen's end. */
    private static final class Screen implements WebSocket.Listener {
        final BlockingQueue<JsonNode> frames = new LinkedBlockingQueue<>();
        final BlockingQueue<byte[]> sound = new LinkedBlockingQueue<>();
        final BlockingQueue<Integer> closed = new LinkedBlockingQueue<>();
        private final StringBuilder partial = new StringBuilder();
        final WebSocket socket;

        Screen() throws Exception {
            socket = HttpClient.newHttpClient().newWebSocketBuilder()
                    .buildAsync(URI.create("ws://127.0.0.1:" + port + VoiceSocket.PATH), this).get(5, TimeUnit.SECONDS);
        }

        void send(String json) throws Exception {
            socket.sendText(json, true).get(5, TimeUnit.SECONDS);
        }

        JsonNode next() throws Exception {
            JsonNode frame = frames.poll(5, TimeUnit.SECONDS);
            assertThat(frame).as("a frame to the screen").isNotNull();
            return frame;
        }

        @Override
        public CompletionStage<?> onText(WebSocket from, CharSequence data, boolean last) {
            partial.append(data);
            if (last) {
                try {
                    frames.add(JsonMappers.DEFAULT.readTree(partial.toString()));
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
                partial.setLength(0);
            }
            from.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onBinary(WebSocket from, ByteBuffer data, boolean last) {
            byte[] bytes = new byte[data.remaining()];
            data.get(bytes);
            sound.add(bytes);
            from.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket from, int code, String reason) {
            closed.add(code);
            return null;
        }
    }

    private static Screen started() throws Exception {
        Screen screen = new Screen();
        screen.send("{\"op\":\"start\",\"token\":\"" + TOKEN + "\",\"instructions\":\"Present.\",\"tools\":[{\"name\":\"show_tab\","
                + "\"description\":\"Shows a tab\",\"parameters\":{\"type\":\"object\"}}]}");
        return screen;
    }

    @Test
    void theModelTheSettingNamesIsOpenedWithTheStoredKeyAndTheScreenSaysWhenSpeechStartsAndEnds() throws Exception {
        Screen screen = started();

        assertThat(MODEL.keys.poll(5, TimeUnit.SECONDS)).isEqualTo(KEY);
        JsonNode setup = MODEL.next().path("setup");
        assertThat(setup.path("model").asText()).isEqualTo("models/voice-model");
        assertThat(setup.at("/generationConfig/speechConfig/voiceConfig/prebuiltVoiceConfig/voiceName").asText())
                .as("a screen that names no voice gets the setting's").isEqualTo("Voice-1");
        assertThat(setup.at("/systemInstruction/parts/0/text").asText()).isEqualTo("Present.");
        assertThat(setup.at("/tools/0/functionDeclarations/0/name").asText()).isEqualTo("show_tab");
        assertThat(setup.at("/realtimeInputConfig/automaticActivityDetection/disabled").asBoolean()).isTrue();

        MODEL.say("{\"setupComplete\":{}}");
        JsonNode ready = screen.next();
        assertThat(ready.path("op").asText()).isEqualTo("ready");
        assertThat(ready.path("inputRate").asInt()).isEqualTo(16000);

        screen.send("{\"op\":\"speechStart\"}");
        screen.socket.sendBinary(ByteBuffer.wrap(new byte[] {1, 2, 3, 4}), true).get(5, TimeUnit.SECONDS);
        screen.send("{\"op\":\"speechEnd\"}");
        assertThat(MODEL.next().at("/realtimeInput/activityStart").isObject()).isTrue();
        JsonNode audio = MODEL.next().at("/realtimeInput/audio");
        assertThat(audio.path("mimeType").asText()).isEqualTo("audio/pcm;rate=16000");
        assertThat(Base64.getDecoder().decode(audio.path("data").asText())).containsExactly(1, 2, 3, 4);
        assertThat(MODEL.next().at("/realtimeInput/activityEnd").isObject()).isTrue();

        screen.socket.sendClose(WebSocket.NORMAL_CLOSURE, "");
        assertThat(MODEL.closed.poll(5, TimeUnit.SECONDS)).as("the model's end closes with the screen's").isEqualTo(1000);
    }

    @Test
    void whatTheModelSaysAndCallsReachesTheScreenAndTheScreensResultReachesTheModel() throws Exception {
        Screen screen = started();
        MODEL.next();
        MODEL.say("{\"setupComplete\":{}}");
        screen.next();

        MODEL.say("{\"serverContent\":{\"modelTurn\":{\"parts\":[{\"inlineData\":{\"mimeType\":\"audio/pcm;rate=24000\",\"data\":\""
                + Base64.getEncoder().encodeToString(new byte[] {9, 8}) + "\"}}]},\"outputTranscription\":{\"text\":\"hello\"}}}");
        assertThat(screen.next().path("op").asText()).isEqualTo("said");
        assertThat(screen.sound.poll(5, TimeUnit.SECONDS)).containsExactly(9, 8);

        MODEL.say("{\"toolCall\":{\"functionCalls\":[{\"id\":\"c1\",\"name\":\"show_tab\",\"args\":{\"tab\":\"monthly\"}}]}}");
        JsonNode call = screen.next();
        assertThat(call.path("op").asText()).isEqualTo("toolCall");
        assertThat(call.at("/args/tab").asText()).isEqualTo("monthly");
        screen.send("{\"op\":\"toolResult\",\"id\":\"c1\",\"name\":\"show_tab\",\"result\":{\"ok\":true},\"when\":\"silent\"}");
        JsonNode result = MODEL.next().at("/toolResponse/functionResponses/0");
        assertThat(result.path("id").asText()).isEqualTo("c1");
        assertThat(result.path("scheduling").asText()).isEqualTo("SILENT");
        assertThat(result.at("/response/ok").asBoolean()).isTrue();

        screen.send("{\"op\":\"note\",\"what\":\"stopped\"}");
        screen.send("{\"op\":\"note\",\"what\":\"words of a person\",\"ms\":3}");
        // Neither ends the connection.
        MODEL.say("{\"serverContent\":{\"interrupted\":true}}");
        assertThat(screen.next().path("op").asText()).isEqualTo("interrupted");
        MODEL.say("{\"serverContent\":{\"turnComplete\":true}}");
        assertThat(screen.next().path("op").asText()).isEqualTo("turnEnd");
    }

    @Test
    void aTurnWithNothingInItIsLoggedWithTheProvidersNameForTheReasonAndNoOther() throws Exception {
        ListAppender<ILoggingEvent> lines = new ListAppender<>();
        lines.start();
        Logger log = (Logger) LoggerFactory.getLogger(VoiceConversation.class);
        log.addAppender(lines);
        try {
            Screen screen = started();
            MODEL.next();
            MODEL.say("{\"setupComplete\":{}}");
            screen.next();
            MODEL.say("{\"serverContent\":{\"turnComplete\":true,\"turnCompleteReason\":\"RESPONSE_REJECTED\"}}");
            assertThat(screen.next().path("op").asText()).isEqualTo("turnEnd");
            MODEL.say("{\"serverContent\":{\"turnComplete\":true,\"turnCompleteReason\":\"words of a person\"}}");
            assertThat(screen.next().path("op").asText()).isEqualTo("turnEnd");
            MODEL.say("{\"toolCall\":{\"functionCalls\":[{\"id\":\"c1\",\"name\":\"carry_on\",\"args\":{}}]}}");
            assertThat(screen.next().path("op").asText()).isEqualTo("toolCall");
            MODEL.say("{\"serverContent\":{\"turnComplete\":true}}");
            assertThat(screen.next().path("op").asText()).isEqualTo("turnEnd");
            screen.socket.sendClose(WebSocket.NORMAL_CLOSURE, "");
            assertThat(MODEL.closed.poll(5, TimeUnit.SECONDS)).isEqualTo(1000);
            await().atMost(5, TimeUnit.SECONDS).untilAsserted(() -> assertThat(List.copyOf(lines.list))
                    .extracting(e -> e.getFormattedMessage().replaceAll("\\d+\\.\\d:", ""))
                    .anyMatch(m -> m.contains("timeline=[emptyTurn(RESPONSE_REJECTED) emptyTurn]")));
        } finally {
            log.detachAppender(lines);
        }
    }

    @Test
    void theLogTellsHowTheConnectionEndedAndFromWhichSideButNoOtherWords() throws Exception {
        Logger log = (Logger) LoggerFactory.getLogger(VoiceConversation.class);
        ListAppender<ILoggingEvent> lines = new ListAppender<>();
        lines.start();
        log.addAppender(lines);
        try {
            for (String why : List.of("app side: 1002", "hello there")) {
                Screen screen = started();
                MODEL.next();
                MODEL.say("{\"setupComplete\":{}}");
                assertThat(screen.next().path("op").asText()).isEqualTo("ready");
                screen.socket.sendClose(WebSocket.NORMAL_CLOSURE, why).get(5, TimeUnit.SECONDS);
            }
            await().atMost(5, TimeUnit.SECONDS).untilAsserted(() -> assertThat(List.copyOf(lines.list))
                    .extracting(ILoggingEvent::getFormattedMessage)
                    .anyMatch(m -> m.contains(" closed=1000(app side: 1002) "))
                    .anyMatch(m -> m.contains(" closed=1000 "))
                    .noneMatch(m -> m.contains("hello")));
        } finally {
            log.detachAppender(lines);
        }
    }

    @Test
    void theVoiceIsTheOneTheScreenNamesElseTheOneThePersonPicked() throws Exception {
        String at = "/setup/generationConfig/speechConfig/voiceConfig/prebuiltVoiceConfig/voiceName";
        CHOSEN.set("Picked");
        started();
        assertThat(MODEL.next().at(at).asText()).isEqualTo("Picked");
        new Screen().send("{\"op\":\"start\",\"token\":\"" + TOKEN + "\",\"voice\":\"Tried\"}");
        assertThat(MODEL.next().at(at).asText()).isEqualTo("Tried");
    }

    @Test
    void theScreenIsToldByACodeWhetherItCanBeTurnedOnAgainAndOnlyTheLogHasTheModelsWords() throws Exception {
        Logger log = (Logger) LoggerFactory.getLogger(VoiceConversation.class);
        ListAppender<ILoggingEvent> lines = new ListAppender<>();
        lines.start();
        log.addAppender(lines);
        try {
            for (var end : Map.of(1008, "voice.refused", 1007, "voice.refused", 1011, "voice.closed").entrySet()) {
                Screen screen = started();
                MODEL.next();
                MODEL.open.close(new CloseStatus(end.getKey(), "words of the model"));
                JsonNode error = screen.next();
                assertThat(error.at("/error/code").asText()).as("closed with " + end.getKey()).isEqualTo(end.getValue());
                assertThat(error.toString()).doesNotContain("words of the model", String.valueOf(end.getKey()));
                assertThat(screen.closed.poll(5, TimeUnit.SECONDS)).isNotNull();
            }
            URL.set("http://127.0.0.1:" + port + "/nowhere/v1beta");
            JsonNode refused = started().next();
            assertThat(refused.at("/error/code").asText()).isEqualTo("voice.refused");
            assertThat(refused.toString()).doesNotContain("404");
            URL.set("http://127.0.0.1:" + RefusingPort.take() + "/gw/v1beta");
            assertThat(started().next().at("/error/code").asText()).isEqualTo("voice.failed");
            assertThat(List.copyOf(lines.list)).extracting(ILoggingEvent::getFormattedMessage)
                    .anyMatch(m -> m.contains("1008 words of the model")).anyMatch(m -> m.contains("1007 words of the model"))
                    .anyMatch(m -> m.contains("1011 words of the model")).anyMatch(m -> m.contains("HTTP 404"));
        } finally {
            log.detachAppender(lines);
        }
    }

    @Test
    void noModelIsReachedForAStrangerOrInADeploymentWithoutAVoiceModelAndASilentSocketIsClosed() throws Exception {
        Screen stranger = new Screen();
        stranger.send("{\"op\":\"start\",\"token\":\"\"}");
        assertThat(stranger.next().at("/error/code").asText()).isEqualTo("auth.required");

        Screen early = new Screen();
        early.send("{\"op\":\"speechStart\"}");
        assertThat(early.next().at("/error/code").asText()).isEqualTo("request.invalid");

        NAME.set("");
        assertThat(started().next().at("/error/code").asText()).isEqualTo("voice.unavailable");
        assertThat(new Screen().closed.poll(5, TimeUnit.SECONDS)).as("nothing said in time").isEqualTo(1008);
        assertThat(MODEL.keys).isEmpty();
    }

    @Test
    void aModelIsTriedWithoutBeingSetAndTheRefusalComesBackAsItWasSaid() throws Exception {
        NAME.set("");
        VoiceService voice = new VoiceService(VoiceSocketTest::provider, () -> "", NAME::get, () -> "Voice-1", new LlmHttpTransport());
        assertThat(voice.test(null, null).message()).isEqualTo("no voice model is named");

        CompletableFuture<VoiceTrial.Result> tried = CompletableFuture.supplyAsync(() -> voice.test("tried-model", null));
        assertThat(MODEL.next().at("/setup/model").asText()).isEqualTo("models/tried-model");
        MODEL.say("{\"setupComplete\":{}}");
        for (int turn = 1; turn <= 2; turn++) {
            assertThat(MODEL.next().at("/clientContent/turnComplete").asBoolean()).isTrue();
            String tenthOfASecond = "{\"serverContent\":{\"modelTurn\":{\"parts\":[{\"inlineData\":{\"mimeType\":"
                    + "\"audio/pcm;rate=24000\",\"data\":\"" + Base64.getEncoder().encodeToString(new byte[4800]) + "\"}}]}}}";
            MODEL.say(tenthOfASecond);
            if (turn == 2) {
                Thread.sleep(400);
                MODEL.say(tenthOfASecond);
            }
            MODEL.say("{\"usageMetadata\":{\"promptTokenCount\":" + turn + ",\"responseTokenCount\":5,\"totalTokenCount\":9},"
                    + "\"serverContent\":{\"turnComplete\":true}}");
        }
        VoiceTrial.Result result = tried.get(5, TimeUnit.SECONDS);
        assertThat(result.ok()).isTrue();
        assertThat(result.firstSoundMs()).hasSize(2);
        assertThat(result.soundMs()).isEqualTo(300);
        assertThat(result.stalledMs().get(0)).isZero();
        assertThat(result.stalledMs().get(1)).as("the second piece came 300 ms after the first had been played")
                .isBetween(200L, 1500L);
        assertThat(result.usage()).extracting(VoiceTrial.Usage::prompt).contains(1);

        CompletableFuture<VoiceTrial.Result> refused = CompletableFuture.supplyAsync(() -> voice.test("other-model", null));
        MODEL.next();
        MODEL.open.close(new CloseStatus(1008, "qap: model not allowed for this key"));
        assertThat(refused.get(5, TimeUnit.SECONDS).message())
                .isEqualTo("closed with 1008: qap: model not allowed for this key");
        URL.set("http://127.0.0.1:" + port + "/nowhere/v1beta");
        assertThat(voice.test("tried-model", null).message()).isEqualTo("HTTP 404");
    }

    @Test
    void theVoiceModelIsCalledOnItsOwnProviderAndNotOnAnotherWhenThatOneIsGone() throws Exception {
        NAME.set("voice-model");
        VoiceService voice = new VoiceService(id -> "own".equals(id) ? defaultModel() : null, () -> "own", NAME::get,
                () -> "Voice-1", new LlmHttpTransport());
        assertThat(voice.available()).isTrue();
        CompletableFuture<VoiceTrial.Result> tried = CompletableFuture.supplyAsync(() -> voice.test(null, null));
        assertThat(MODEL.next().at("/setup/model").asText()).isEqualTo("models/voice-model");
        MODEL.open.close(new CloseStatus(1008, "no such model"));
        assertThat(tried.get(5, TimeUnit.SECONDS).message()).contains("no such model");

        assertThat(voice.on("gone").available()).isFalse();
        assertThat(voice.on("gone").test(null, null).message()).contains("provider is gone");
        assertThat(voice.available()).as("what was tried is not kept").isTrue();
    }

    @Test
    void whatTheModelDoesWhenItHearsSomebodyIsRehearsedWithWordsItSpokeItself() throws Exception {
        VoiceService voice = new VoiceService(VoiceSocketTest::provider, () -> "", NAME::get, () -> "Voice-1", new LlmHttpTransport());
        VoiceRehearsal.Scene scene = new VoiceRehearsal.Scene("Present.", "Begin.", "Why?", 0, true,
                List.of(new GeminiLive.Tool("show_tab", "Shows a tab", null)));
        CompletableFuture<VoiceRehearsal.Result> run = CompletableFuture.supplyAsync(() -> voice.rehearse(null, null, scene));
        MODEL.next();
        MODEL.say("{\"setupComplete\":{}}");
        assertThat(MODEL.next().at("/clientContent/turns/0/parts/0/text").asText()).isEqualTo("Why?");
        String sound = "{\"serverContent\":{\"outputTranscription\":{\"text\":\"Why?\"},\"modelTurn\":{\"parts\":[{\"inlineData\":"
                + "{\"mimeType\":\"audio/pcm;rate=24000\",\"data\":\"" + Base64.getEncoder().encodeToString(new byte[4800])
                + "\"}}]},\"turnComplete\":true}}";
        MODEL.say(sound);

        JsonNode setup = MODEL.next().path("setup");
        assertThat(setup.at("/realtimeInputConfig/activityHandling").asText()).isEqualTo("NO_INTERRUPTION");
        MODEL.say("{\"setupComplete\":{}}");
        assertThat(MODEL.next().at("/clientContent/turns/0/parts/0/text").asText()).isEqualTo("Begin.");
        MODEL.say(sound);
        assertThat(MODEL.next().at("/realtimeInput/activityStart").isObject()).isTrue();
        assertThat(Base64.getDecoder().decode(MODEL.next().at("/realtimeInput/audio/data").asText()))
                .as("100 ms at the rate the model hears").hasSize(3200);
        for (int quiet = 0; quiet < 5; quiet++) {
            assertThat(Base64.getDecoder().decode(MODEL.next().at("/realtimeInput/audio/data").asText())).containsOnly(0);
        }
        assertThat(MODEL.next().at("/realtimeInput/activityEnd").isObject()).isTrue();
        MODEL.say("{\"toolCall\":{\"functionCalls\":[{\"id\":\"c1\",\"name\":\"show_tab\",\"args\":{}}]}}");
        assertThat(MODEL.next().at("/toolResponse/functionResponses/0/response/ok").asBoolean()).isTrue();

        VoiceRehearsal.Result result = run.get(10, TimeUnit.SECONDS);
        assertThat(result.ok()).isTrue();
        assertThat(result.spoken()).isEqualTo("Why?");
        assertThat(result.events()).extracting(VoiceRehearsal.Event::what)
                .containsSubsequence("sound", "speechStart", "speechStop", "speechEnd", "toolCall");
    }

    private static final String HANDLE = "{\"sessionResumptionUpdate\":{\"newHandle\":\"%s\",\"resumable\":true}}";

    /** The model's end said that it goes, and the agent is in a new connection that has not been accepted yet. */
    private static void movedOn(String handle) throws Exception {
        JsonNode setup = MODEL.next().path("setup");
        assertThat(setup.at("/sessionResumption/handle").asText()).isEqualTo(handle);
        assertThat(setup.path("model").asText()).as("the model it began with").isEqualTo("models/voice-model");
        assertThat(setup.at("/generationConfig/speechConfig/voiceConfig/prebuiltVoiceConfig/voiceName").asText())
                .as("the voice it began with").isEqualTo("Voice-1");
        assertThat(MODEL.closed.poll(5, TimeUnit.SECONDS)).as("the old connection is closed").isNotNull();
    }

    @Test
    void theTalkGoesOnInANewConnectionBeforeTheModelEndsTheOldOne() throws Exception {
        Screen screen = started();
        assertThat(MODEL.next().at("/setup/sessionResumption").isObject()).isTrue();
        CHOSEN.set("Picked-later");
        NAME.set("another-model");
        URL.set("http://127.0.0.1:" + port + "/another-provider/v1beta");
        MODEL.say("{\"setupComplete\":{}}");
        screen.next();
        MODEL.say(HANDLE.formatted("h1"));
        MODEL.say("{\"serverContent\":{\"outputTranscription\":{\"text\":\"one\"}}}");
        screen.next();
        MODEL.say("{\"goAway\":{\"timeLeft\":\"50s\"}}");
        MODEL.say("{\"serverContent\":{\"turnComplete\":true}}");
        assertThat(screen.next().path("op").asText()).isEqualTo("turnEnd");
        assertThat(MODEL.got.poll(300, TimeUnit.MILLISECONDS)).as("h1 does not know what was said since").isNull();

        MODEL.say(HANDLE.formatted("h2"));
        movedOn("h2");
        screen.send("{\"op\":\"text\",\"text\":\"next step\"}");
        assertThat(MODEL.got.poll(300, TimeUnit.MILLISECONDS)).as("kept until the model is ready").isNull();
        MODEL.say("{\"setupComplete\":{}}");
        assertThat(MODEL.next().at("/clientContent/turns/0/parts/0/text").asText()).isEqualTo("next step");
        MODEL.say("{\"serverContent\":{\"outputTranscription\":{\"text\":\"two\"}}}");
        assertThat(screen.next().path("text").asText()).as("the screen hears of nothing but the words").isEqualTo("two");
        assertThat(screen.closed).isEmpty();
    }

    @Test
    void aModelThatGoesInTheMiddleOfATurnIsLeftAndTheScreenIsToldWhatWasLost() throws Exception {
        Screen screen = started();
        MODEL.next();
        MODEL.say("{\"setupComplete\":{}}");
        screen.next();
        MODEL.say(HANDLE.formatted("h1"));
        MODEL.say("{\"toolCall\":{\"functionCalls\":[{\"id\":\"c1\",\"name\":\"show_tab\",\"args\":{}}]}}");
        screen.next();
        MODEL.say("{\"goAway\":{\"timeLeft\":\"9.5s\"}}");
        movedOn("h1");
        JsonNode lost = screen.next();
        assertThat(lost.path("op").asText()).isEqualTo("toolCancelled");
        assertThat(lost.at("/ids/0").asText()).isEqualTo("c1");
        assertThat(screen.next().path("op").asText()).isEqualTo("turnEnd");
        MODEL.say("{\"setupComplete\":{}}");
        screen.send("{\"op\":\"toolResult\",\"id\":\"c1\",\"name\":\"show_tab\",\"result\":{}}");
        screen.send("{\"op\":\"text\",\"text\":\"go on\"}");
        assertThat(MODEL.next().has("clientContent")).as("the new connection knows no such call").isTrue();

        MODEL.say(HANDLE.formatted("h2"));
        MODEL.say("{\"serverContent\":{\"outputTranscription\":{\"text\":\"x\"}}}");
        screen.next();
        MODEL.open.close(new CloseStatus(1011, "gone"));
        assertThat(MODEL.next().at("/setup/sessionResumption/handle").asText()).isEqualTo("h2");
        screen.next();
        MODEL.open.close(new CloseStatus(1007, "bad handle"));
        assertThat(screen.next().at("/error/code").asText()).as("one that is not taken up again ends it, and can be turned on anew")
                .isEqualTo("voice.closed");
    }

    @Test
    void aMoveInAQuietMomentIsTheOnlyOneForThatWarning() throws Exception {
        Screen screen = started();
        MODEL.next();
        MODEL.say("{\"setupComplete\":{}}");
        screen.next();
        MODEL.say(HANDLE.formatted("h1"));
        MODEL.say("{\"goAway\":{\"timeLeft\":\"11s\"}}");
        movedOn("h1");
        MODEL.say("{\"setupComplete\":{}}");
        MODEL.say(HANDLE.formatted("h2"));
        MODEL.say("{\"serverContent\":{\"outputTranscription\":{\"text\":\"in the middle\"}}}");
        screen.next();
        assertThat(MODEL.got.poll(2, TimeUnit.SECONDS)).as("the old connection's last moment moves nothing").isNull();
        assertThat(screen.frames).isEmpty();
    }

    // Seen in production: a voice left on in a silent room went off by itself when its second connection ran out.
    @Test
    void aTalkInWhichNobodySpokeSinceItMovedMovesAgainButNotFromAConnectionThatJustBreaks() throws Exception {
        Screen screen = started();
        MODEL.next();
        MODEL.say("{\"setupComplete\":{}}");
        screen.next();
        MODEL.say(HANDLE.formatted("h1"));
        for (int n = 0; n < 2; n++) {
            MODEL.say("{\"goAway\":{\"timeLeft\":\"11s\"}}");
            movedOn("h1");
            MODEL.say("{\"setupComplete\":{}}");
        }
        screen.send("{\"op\":\"text\",\"text\":\"still there?\"}");
        assertThat(MODEL.next().at("/clientContent/turns/0/parts/0/text").asText()).isEqualTo("still there?");

        MODEL.open.close(new CloseStatus(1011, "gone"));
        assertThat(screen.next().at("/error/code").asText()).as("else it would be opened again and again").isEqualTo("voice.closed");
    }

    // Seen in production on 2026-12-31: a voice nobody had said a word to went off by itself after nine and a half minutes, twice.
    @Test
    void aVoiceNobodySpokeToGoesOnInANewConversationWithWhatItBeganWith() throws Exception {
        Screen screen = started();
        MODEL.next();
        CHOSEN.set("Picked-later");
        NAME.set("another-model");
        MODEL.say("{\"setupComplete\":{}}");
        screen.next();
        for (String timeLeft : List.of("50s", "11s")) {
            MODEL.say("{\"goAway\":{\"timeLeft\":\"" + timeLeft + "\"}}");
            JsonNode setup = MODEL.next().path("setup");
            assertThat(setup.path("sessionResumption").isObject()).isTrue();
            assertThat(setup.path("sessionResumption").has("handle")).as("there is nothing to go on with").isFalse();
            assertThat(setup.path("model").asText()).isEqualTo("models/voice-model");
            assertThat(setup.at("/generationConfig/speechConfig/voiceConfig/prebuiltVoiceConfig/voiceName").asText()).isEqualTo("Voice-1");
            assertThat(setup.at("/systemInstruction/parts/0/text").asText()).isEqualTo("Present.");
            assertThat(setup.at("/tools/0/functionDeclarations/0/name").asText()).isEqualTo("show_tab");
            assertThat(MODEL.closed.poll(5, TimeUnit.SECONDS)).as("the old connection is closed").isNotNull();
            MODEL.say("{\"setupComplete\":{}}");
        }
        screen.send("{\"op\":\"text\",\"text\":\"hello\"}");
        assertThat(MODEL.next().at("/clientContent/turns/0/parts/0/text").asText()).isEqualTo("hello");
        assertThat(screen.frames).as("the screen hears of nothing").isEmpty();
        assertThat(screen.closed).isEmpty();

        MODEL.say("{\"goAway\":{\"timeLeft\":\"11s\"}}");
        assertThat(MODEL.got.poll(2, TimeUnit.SECONDS)).as("a new conversation would not know what was said").isNull();
        MODEL.open.close(new CloseStatus(1000, "GoAway deadline exceeded"));
        assertThat(screen.next().at("/error/code").asText()).isEqualTo("voice.closed");
    }

    @Test
    void aConnectionThatEndsUnannouncedBeforeAnythingWasSaidIsNotOpenedAgainAndAgain() throws Exception {
        Screen screen = started();
        MODEL.next();
        MODEL.say("{\"setupComplete\":{}}");
        screen.next();
        MODEL.say("{\"goAway\":{\"timeLeft\":\"50s\"}}");
        MODEL.next();
        MODEL.closed.poll(5, TimeUnit.SECONDS);
        MODEL.say("{\"setupComplete\":{}}");
        MODEL.open.close(new CloseStatus(1011, "gone"));
        assertThat(screen.next().at("/error/code").asText()).isEqualTo("voice.closed");
        assertThat(MODEL.got.poll(300, TimeUnit.MILLISECONDS)).isNull();
    }

    @Test
    void aPersonWhoSpeaksThroughAMoveIsHeardFromTheStartInTheNewConnection() throws Exception {
        Screen screen = started();
        MODEL.next();
        MODEL.say("{\"setupComplete\":{}}");
        screen.next();
        MODEL.say(HANDLE.formatted("h1"));
        MODEL.say("{\"serverContent\":{\"outputTranscription\":{\"text\":\"x\"}}}");
        screen.next();
        screen.send("{\"op\":\"speechStart\"}");
        assertThat(MODEL.next().at("/realtimeInput/activityStart").isObject()).isTrue();

        CountDownLatch door = new CountDownLatch(1);
        MODEL.door = door;
        MODEL.knocks.clear();
        MODEL.open.close(new CloseStatus(1011, "gone"));
        assertThat(MODEL.knocks.poll(5, TimeUnit.SECONDS)).as("a new connection is being opened").isTrue();
        screen.socket.sendBinary(ByteBuffer.wrap(new byte[] {1, 2}), true).get(5, TimeUnit.SECONDS);
        // The sound has to be with the agent before the new connection is.
        Thread.sleep(300);
        door.countDown();
        assertThat(MODEL.next().at("/setup/sessionResumption/handle").asText()).isEqualTo("h1");
        MODEL.say("{\"setupComplete\":{}}");
        screen.send("{\"op\":\"speechEnd\"}");
        assertThat(MODEL.next().at("/realtimeInput/activityStart").isObject()).as("the start comes first").isTrue();
        assertThat(MODEL.next().at("/realtimeInput/audio").isObject()).isTrue();
        assertThat(MODEL.next().at("/realtimeInput/activityEnd").isObject()).isTrue();
    }

    /** A buzz with every harmonic of its pitch, as a voice has. */
    private static byte[] buzz(int hz, int ms) {
        byte[] pcm = new byte[GeminiLive.OUTPUT_RATE / 1000 * ms * 2];
        for (int i = 0; i < pcm.length / 2; i++) {
            double value = 0;
            for (int harmonic = 1; harmonic <= 8; harmonic++) {
                value += Math.sin(2 * Math.PI * hz * harmonic * i / GeminiLive.OUTPUT_RATE) / harmonic;
            }
            short sample = (short) (value * 5000);
            pcm[2 * i] = (byte) sample;
            pcm[2 * i + 1] = (byte) (sample >> 8);
        }
        return pcm;
    }

    @Test
    void aVoiceThatChangesBetweenTwoAnswersIsSeenInTheirPitch() throws Exception {
        VoiceService voice = new VoiceService(VoiceSocketTest::provider, () -> "", NAME::get, () -> "Voice-1", new LlmHttpTransport());
        CompletableFuture<VoiceSteadiness.Result> run = CompletableFuture.supplyAsync(() -> voice.steadiness(null, "Voice-2",
                new VoiceSteadiness.Script("", List.of("One.", "Two.", "Three."), "ko-KR", false)));
        JsonNode speech = MODEL.next().at("/setup/generationConfig/speechConfig");
        assertThat(speech.at("/voiceConfig/prebuiltVoiceConfig/voiceName").asText()).isEqualTo("Voice-2");
        assertThat(speech.path("languageCode").asText()).isEqualTo("ko-KR");
        MODEL.say("{\"setupComplete\":{}}");
        for (int hz : new int[] {210, 120, 0}) {
            MODEL.next();
            byte[] sound = hz == 0 ? new byte[48_000] : buzz(hz, 1000);
            MODEL.say("{\"serverContent\":{\"modelTurn\":{\"parts\":[{\"inlineData\":{\"mimeType\":\"audio/pcm;rate=24000\","
                    + "\"data\":\"" + Base64.getEncoder().encodeToString(sound) + "\"}}]},\"turnComplete\":true}}");
        }
        List<VoiceSteadiness.Spoken> spoken = run.get(10, TimeUnit.SECONDS).spoken();
        assertThat(spoken).extracting(VoiceSteadiness.Spoken::ms).containsExactly(1000L, 1000L, 1000L);
        assertThat(spoken.get(0).pitchHz()).isBetween(205, 215);
        assertThat(spoken.get(1).pitchHz()).isBetween(117, 123);
        assertThat(spoken.get(2).pitchHz()).as("silence has no pitch").isNull();

        CompletableFuture<VoiceSteadiness.Result> unnamed = CompletableFuture.supplyAsync(() -> voice.steadiness(null,
                VoiceSteadiness.UNNAMED, new VoiceSteadiness.Script("", List.of("One."), "", false)));
        assertThat(MODEL.next().at("/setup/generationConfig").has("speechConfig")).isFalse();
        MODEL.open.close(new CloseStatus(1008, "no"));
        assertThat(unnamed.get(5, TimeUnit.SECONDS).message()).isEqualTo("closed with 1008: no");
    }

    @Test
    void whatIsSaidRightAfterTheConversationMovedIsTriedWithoutWaitingForIt() throws Exception {
        VoiceService voice = new VoiceService(VoiceSocketTest::provider, () -> "", NAME::get, () -> "Voice-1", new LlmHttpTransport());
        CompletableFuture<VoiceSteadiness.Result> run = CompletableFuture.supplyAsync(() -> voice.steadiness(null, null,
                new VoiceSteadiness.Script("Speak.", List.of("One.", "Two.", "Three."), "", true)));
        for (int n = 0; n < 3; n++) {
            JsonNode setup = MODEL.next().path("setup");
            assertThat(setup.at("/systemInstruction/parts/0/text").asText()).isEqualTo("Speak.");
            assertThat(setup.path("sessionResumption").path("handle").asText()).isEqualTo(n == 0 ? "" : "after-" + (n - 1));
            MODEL.say("{\"setupComplete\":{}}");
            MODEL.next();
            MODEL.say("{\"sessionResumptionUpdate\":{\"resumable\":true,\"newHandle\":\"too-early\"}}");
            MODEL.say("{\"serverContent\":{\"outputTranscription\":{\"text\":\"said " + n + "\"},\"turnComplete\":true}}");
            MODEL.say("{\"sessionResumptionUpdate\":{\"resumable\":true,\"newHandle\":\"after-" + n + "\"}}");
        }
        VoiceSteadiness.Result result = run.get(10, TimeUnit.SECONDS);
        assertThat(result.message()).isNull();
        assertThat(result.spoken()).extracting(VoiceSteadiness.Spoken::said).containsExactly("said 0", "said 1", "said 2");
    }
}
