package com.daquv.quviagent.dictation;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.daquv.quviagent.llm.LlmClient;
import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;

/**
 * Purpose: boundary — agent↔Gemini HTTP 의 받아쓰기 contract(quvi {@code DictationServiceTest} 를 옮겼다). 녹음 한 건은
 * {@code generateContent} 한 번으로 간다: 오디오는 컨테이너 형식만 적힌 {@code inlineData}, 지시는 고정 문장, 온도는 0. 답은 첫
 * candidate 의 글이고, 정상 종료가 아닌 답은 글이 있어도 받아쓴 것으로 치지 않는다. 마이크는 받아쓰기 모델 이름이 있고 provider 가
 * 오디오를 보낼 wire 를 가질 때만 선다.
 *
 * Rule: CW-I15
 */
class DictationServiceTest {

    private HttpServer server;
    private ExecutorService pool;
    private String url;
    private final AtomicReference<String> received = new AtomicReference<>();
    private final ObjectMapper mapper = new ObjectMapper();
    private final DictationService service = new DictationService(() -> null, "", new LlmHttpTransport());

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        pool = Executors.newFixedThreadPool(2);
        server.setExecutor(pool);
        server.start();
        url = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1beta/models/gemini-2.5-flash:generateContent";
    }

    @AfterEach
    void stop() {
        server.stop(0);
        pool.shutdownNow();
    }

    private void serve(int status, String body) {
        server.createContext("/", exchange -> {
            received.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
    }

    private LlmClient gemini() {
        return new LlmClient(LlmConfig.builder()
                .url(url).modelName("gemini-2.5-flash").modelType("gemini")
                .temperature(0.0).maxTokens(1024).thinkingBudget(0).verbosity("").effortLevel("")
                .apiKey("test-key").jsonKeyFile("").build(), new LlmHttpTransport());
    }

    private static String answer(String text, String finishReason) {
        return "{\"candidates\":[{\"content\":{\"role\":\"model\",\"parts\":[{\"text\":\"" + text + "\"}]},"
                + "\"finishReason\":\"" + finishReason + "\"}]}";
    }

    @Test
    @Timeout(30)
    void theRecordingGoesAsInlineAudioWithTheFixedInstructionAndComesBackAsTrimmedText() throws IOException {
        serve(200, answer("  배포 상태 알려 줘 ", "STOP"));
        byte[] audio = {1, 2, 3, 4};

        DictationService.Result result = service.transcribe(gemini(), audio, "audio/webm;codecs=opus", false);

        assertThat(result).isEqualTo(new DictationService.Text("배포 상태 알려 줘"));
        JsonNode body = mapper.readTree(received.get());
        JsonNode parts = body.at("/contents/0/parts");
        assertThat(parts.get(0).at("/inlineData/mimeType").asText()).isEqualTo("audio/webm");
        assertThat(parts.get(0).at("/inlineData/data").asText()).isEqualTo(Base64.getEncoder().encodeToString(audio));
        assertThat(parts.get(1).get("text").asText()).isEqualTo(DictationService.INSTRUCTION);
    }

    @Test
    @Timeout(30)
    void askedForEveryWordAGeneralModelIsToldToLeaveNothingOut() throws IOException {
        serve(200, answer("세 시, 아니 네 시", "STOP"));

        service.transcribe(gemini(), new byte[]{1}, "audio/webm", true);

        assertThat(mapper.readTree(received.get()).at("/contents/0/parts/1/text").asText())
                .isEqualTo(DictationService.VERBATIM_INSTRUCTION);
    }

    @Test
    @Timeout(30)
    void anAnswerThatDidNotFinishNormallyIsNotATranscript() {
        serve(200, answer("절반만", "MAX_TOKENS"));

        assertThat(service.transcribe(gemini(), new byte[]{1}, "audio/webm", false)).isInstanceOf(DictationService.Failed.class);
    }

    @Test
    @Timeout(30)
    void aRefusalFromTheModelEndpointIsAFailureOfThatRecordingNotAnException() {
        serve(503, "{\"error\":{\"message\":\"overloaded\"}}");

        assertThat(service.transcribe(gemini(), new byte[]{1}, "audio/webm", false)).isInstanceOf(DictationService.Failed.class);
    }

    @Test
    void theMicrophoneStandsOnlyWhereADictationModelIsNamedOnAProviderThatTakesAudio() {
        assertThat(DictationService.wireOf(null, "gemini")).isNull();
        assertThat(DictationService.wireOf("  ", "gemini")).isNull();
        assertThat(DictationService.wireOf("gemini-2.5-flash", null)).isNull();
        assertThat(DictationService.wireOf("gemini-2.5-flash", "Gemini")).isEqualTo(DictationService.Wire.GEMINI);
        assertThat(DictationService.wireOf("whisper-1", "gpt")).isEqualTo(DictationService.Wire.TRANSCRIPTION);
        assertThat(DictationService.wireOf("whisper", "vllm")).isEqualTo(DictationService.Wire.TRANSCRIPTION_THEN_CHAT);
        assertThat(DictationService.wireOf("claude-x", "claude")).isNull();

        LlmConfig vllm = LlmConfig.builder().modelType("vllm").modelName("qwen").url("http://127.0.0.1:1").build();
        assertThat(new DictationService(() -> vllm, "whisper", new LlmHttpTransport()).available()).isTrue();
        assertThat(new DictationService(() -> vllm, "", new LlmHttpTransport()).available()).isFalse();
        assertThat(new DictationService(() -> null, "whisper", new LlmHttpTransport()).available()).isFalse();
        assertThat(new DictationService(() -> vllm, "", new LlmHttpTransport()).transcribe(new byte[]{1}, "audio/webm", false))
                .isInstanceOf(DictationService.Unavailable.class);
    }

    @Test
    void theModelReadsTheContainerNotTheCodec() {
        assertThat(DictationService.mimeOf("audio/webm;codecs=opus")).isEqualTo("audio/webm");
        assertThat(DictationService.mimeOf("Audio/MP4")).isEqualTo("audio/mp4");
        assertThat(DictationService.mimeOf("application/octet-stream")).isEqualTo("audio/webm");
        assertThat(DictationService.mimeOf(null)).isEqualTo("audio/webm");
    }
}
