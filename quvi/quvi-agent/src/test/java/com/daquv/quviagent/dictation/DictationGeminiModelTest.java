package com.daquv.quviagent.dictation;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;

/**
 * Purpose: invariant — 기본 모델의 주소에 그 모델 이름이 박혀 있어도 녹음은 받아쓰기 모델로 간다. 받아쓰기 전용 모델에는 오디오와
 * 받아쓰기 설정만 가고(지시문·temperature·thinkingConfig 없음), 답은 text part, 없으면 audioTranscription part 에서 읽는다.
 *
 * Rule: AGH-I28
 */
@Timeout(30)
class DictationGeminiModelTest {

    private static final byte[] AUDIO = {1, 2, 3, 4};

    private final ObjectMapper mapper = new ObjectMapper();
    private final List<String> paths = new CopyOnWriteArrayList<>();
    private final List<String> bodies = new CopyOnWriteArrayList<>();
    private HttpServer server;
    private ExecutorService pool;
    private String base;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        pool = Executors.newFixedThreadPool(2);
        server.setExecutor(pool);
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1beta/models/";
    }

    @AfterEach
    void stop() {
        server.stop(0);
        pool.shutdownNow();
    }

    private void serve(int status, String body) {
        server.createContext("/", exchange -> {
            String sent = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            // 모델 정보를 묻는 GET 은 녹음이 가는 호출이 아니다
            if ("POST".equals(exchange.getRequestMethod())) {
                paths.add(exchange.getRequestURI().toString());
                bodies.add(sent);
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
    }

    private DictationService.Result dictate(String dictationModel) {
        return dictate(dictationModel, false);
    }

    private DictationService.Result dictate(String dictationModel, boolean verbatim) {
        LlmConfig conversation = LlmConfig.builder()
                .url(base + "gemini-4-chat:generateContent").modelName("gemini-4-chat").modelType("gemini")
                .temperature(0.7).topP(0.9).maxTokens(1024).thinkingBudget(0).apiKey("test-key").build();
        return new DictationService(() -> conversation, dictationModel, new LlmHttpTransport())
                .transcribe(AUDIO, "audio/webm;codecs=opus", verbatim);
    }

    private static String parts(String parts) {
        return "{\"candidates\":[{\"content\":{\"role\":\"model\",\"parts\":[" + parts + "]},\"finishReason\":\"STOP\"}]}";
    }

    @Test
    void aTranscriptionModelIsCalledByItsOwnNameWithTheAudioAndItsSettingOnly() throws IOException {
        serve(200, parts("{\"text\":\" 배포 상태 \"},{\"text\":\"알려 줘\\n\"}"));

        assertThat(dictate("gemini-3.5-transcribe")).isEqualTo(new DictationService.Text("배포 상태 알려 줘"));

        assertThat(paths).containsExactly("/v1beta/models/gemini-3.5-transcribe:generateContent");
        JsonNode expected = mapper.valueToTree(Map.of(
                "contents", List.of(Map.of("role", "user", "parts", List.of(Map.of("inlineData",
                        Map.of("mimeType", "audio/webm", "data", Base64.getEncoder().encodeToString(AUDIO)))))),
                "generationConfig", Map.of("audioTranscriptionConfig", Map.of("mode", "SMART"))));
        assertThat(mapper.readTree(bodies.get(0))).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {"gemini-transcribe-1@us", "gemini-3.5-transcribe@us"})
    void aNameThatPicksALocationGoesOutAsWrittenAndIsStillATranscriptionModel(String name) throws IOException {
        serve(200, parts("{\"text\":\"배포 상태\"}"));

        assertThat(dictate(name)).isEqualTo(new DictationService.Text("배포 상태"));

        assertThat(paths).containsExactly("/v1beta/models/" + name + ":generateContent");
        assertThat(mapper.readTree(bodies.get(0)).at("/generationConfig/audioTranscriptionConfig/mode").asText())
                .isEqualTo("SMART");
    }

    @Test
    void askedForEveryWordATranscriptionModelIsToldNotToTidyUpWhatWasSaid() throws IOException {
        serve(200, parts("{\"text\":\"세 시, 아니 네 시\"}"));

        dictate("gemini-transcribe-1@us", true);

        assertThat(mapper.readTree(bodies.get(0)).at("/generationConfig"))
                .isEqualTo(mapper.valueToTree(Map.of("audioTranscriptionConfig", Map.of("mode", "VERBATIM"))));
    }

    @Test
    void anotherGeneralModelIsAlsoCalledByItsOwnNameAndKeepsTheInstruction() throws IOException {
        serve(200, parts("{\"text\":\"배포 상태\"}"));

        assertThat(dictate("gemini-3-flash")).isEqualTo(new DictationService.Text("배포 상태"));

        assertThat(paths).containsExactly("/v1beta/models/gemini-3-flash:generateContent");
        JsonNode body = mapper.readTree(bodies.get(0));
        assertThat(body.at("/contents/0/parts/1/text").asText()).isEqualTo(DictationService.INSTRUCTION);
        assertThat(body.at("/generationConfig/temperature").asDouble()).isZero();
        assertThat(body.at("/generationConfig/audioTranscriptionConfig").isMissingNode()).isTrue();
    }

    @Test
    void wordsInATranscriptionPartAreReadOnlyWhereThereIsNoText() {
        serve(200, parts("{\"audioTranscription\":{\"words\":[{\"word\":\"배포\"},{\"word\":\"상태\"}]}}"));

        assertThat(dictate("gemini-3.5-transcribe")).isEqualTo(new DictationService.Text("배포 상태"));
    }

    @Test
    void anAnswerWithNothingHeardIsEmptyTextNotAFailure() {
        serve(200, "{\"candidates\":[{\"content\":{\"role\":\"model\"},\"finishReason\":\"STOP\"}]}");

        assertThat(dictate("gemini-3.5-transcribe")).isEqualTo(new DictationService.Text(""));
    }

    @Test
    void anAnswerOfAnUnknownKindOrCutShortIsAFailureNotSilence() {
        serve(200, parts("{\"somethingNew\":{}}"));
        assertThat(dictate("gemini-3.5-transcribe")).isInstanceOf(DictationService.Failed.class);

        server.removeContext("/");
        serve(200, parts("{\"text\":\"절반만\"}").replace("STOP", "MAX_TOKENS"));
        assertThat(dictate("gemini-3.5-transcribe")).isInstanceOf(DictationService.Failed.class);
    }

    @Test
    void aRefusedRecordingIsNotSentAgainWithAThinkingLevel() {
        serve(400, "{\"error\":{\"code\":400,\"message\":\"invalid argument\"}}");

        assertThat(dictate("gemini-3.5-transcribe")).isInstanceOf(DictationService.Failed.class);
        assertThat(bodies).hasSize(1);
    }
}
