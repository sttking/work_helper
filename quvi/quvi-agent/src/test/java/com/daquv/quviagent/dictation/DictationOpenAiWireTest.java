package com.daquv.quviagent.dictation;

import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: boundary — agent↔OpenAI 꼴 provider 의 받아쓰기 contract. 녹음은 먼저 Transcriptions wire 로 받아쓰기 모델
 * 이름과 함께 multipart 로 간다. vLLM 에서 그 모델이 Transcriptions 를 거절하면 같은 녹음이 Chat Completions 의
 * {@code input_audio} 로 가고, 그 뒤 같은 모델의 녹음은 곧장 chat 으로 간다. 모델과 무관한 실패(5xx)는 chat 으로
 * 넘기지 않고 그 녹음의 실패다. gpt 는 Transcriptions 만 쓴다.
 *
 * Rule: CW-I15
 */
class DictationOpenAiWireTest {

    private static final byte[] AUDIO = {1, 2, 3, 4};

    private HttpServer server;
    private ExecutorService pool;
    private String base;
    private final Map<String, AtomicInteger> hits = new ConcurrentHashMap<>();
    private final AtomicReference<String> lastTranscription = new AtomicReference<>();
    private final AtomicReference<String> lastChat = new AtomicReference<>();
    private final AtomicReference<String> lastAuthorization = new AtomicReference<>();
    private final ObjectMapper mapper = new ObjectMapper();
    private final DictationService service = new DictationService(() -> null, "", new LlmHttpTransport());

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        pool = Executors.newFixedThreadPool(2);
        server.setExecutor(pool);
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
    }

    @AfterEach
    void stop() {
        server.stop(0);
        pool.shutdownNow();
    }

    // multipart 는 녹음 바이트를 1:1 로 비교하려고 ISO-8859-1 로, chat 의 JSON 은 UTF-8 로 읽는다
    private void serve(String path, int status, String body, AtomicReference<String> sink, Charset charset) {
        server.createContext(path, exchange -> {
            hits.computeIfAbsent(path, k -> new AtomicInteger()).incrementAndGet();
            sink.set(new String(exchange.getRequestBody().readAllBytes(), charset));
            lastAuthorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
    }

    private void transcriptions(int status, String body) {
        serve("/v1/audio/transcriptions", status, body, lastTranscription, StandardCharsets.ISO_8859_1);
    }

    private void chat(String text) {
        serve("/v1/chat/completions", 200, "{\"id\":\"c\",\"object\":\"chat.completion\",\"model\":\"m\","
                + "\"choices\":[{\"index\":0,\"message\":{\"role\":\"assistant\",\"content\":\"" + text + "\"},"
                + "\"finish_reason\":\"stop\"}],"
                + "\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":1,\"total_tokens\":2}}", lastChat, StandardCharsets.UTF_8);
    }

    private int hitsOf(String path) {
        AtomicInteger n = hits.get(path);
        return n == null ? 0 : n.get();
    }

    private LlmConfig config(String modelType, String dictationModel) {
        return LlmConfig.builder()
                .url(base).modelName(dictationModel).modelType(modelType)
                .temperature(0.0).maxTokens(1024).thinkingBudget(0).verbosity("").effortLevel("")
                .apiKey("test-key").jsonKeyFile("").build();
    }

    @Test
    @Timeout(30)
    void gptSendsTheRecordingToTranscriptionsAsMultipartWithTheDictationModel() {
        transcriptions(200, "{\"text\":\"  배포 상태 알려 줘 \"}");
        chat("쓰이면 안 된다");

        DictationService.Result result = service.transcribe(config("gpt", "whisper-1"),
                DictationService.Wire.TRANSCRIPTION, AUDIO, "audio/webm;codecs=opus", false);

        assertThat(result).isEqualTo(new DictationService.Text("배포 상태 알려 줘"));
        String body = lastTranscription.get();
        assertThat(body).contains("name=\"model\"\r\n\r\nwhisper-1\r\n");
        assertThat(body).contains("filename=\"recording.webm\"").contains("Content-Type: audio/webm\r\n\r\n");
        assertThat(body).contains(new String(AUDIO, StandardCharsets.ISO_8859_1));
        assertThat(lastAuthorization.get()).isEqualTo("Bearer test-key");
        assertThat(hitsOf("/v1/chat/completions")).isZero();
    }

    @Test
    @Timeout(30)
    void vllmFallsBackToChatInputAudioWhenTheModelRefusesTranscriptionsAndRemembersIt() throws IOException {
        transcriptions(400, "{\"error\":{\"message\":\"The model does not support Transcriptions API\"}}");
        chat(" 이번 달 매출 ");
        LlmConfig config = config("vllm", "ultravox-" + base);

        DictationService.Result first = service.transcribe(config,
                DictationService.Wire.TRANSCRIPTION_THEN_CHAT, AUDIO, "audio/ogg", false);
        DictationService.Result second = service.transcribe(config,
                DictationService.Wire.TRANSCRIPTION_THEN_CHAT, AUDIO, "audio/ogg", false);

        assertThat(first).isEqualTo(new DictationService.Text("이번 달 매출"));
        assertThat(second).isEqualTo(new DictationService.Text("이번 달 매출"));
        assertThat(hitsOf("/v1/audio/transcriptions")).isEqualTo(1);
        assertThat(hitsOf("/v1/chat/completions")).isEqualTo(2);
        JsonNode body = mapper.readTree(lastChat.get());
        assertThat(body.get("model").asText()).isEqualTo("ultravox-" + base);
        JsonNode parts = body.at("/messages/0/content");
        assertThat(parts.get(0).get("type").asText()).isEqualTo("input_audio");
        assertThat(parts.get(0).at("/input_audio/data").asText()).isEqualTo(Base64.getEncoder().encodeToString(AUDIO));
        assertThat(parts.get(0).at("/input_audio/format").asText()).isEqualTo("ogg");
        assertThat(parts.get(1).get("text").asText()).isEqualTo(DictationService.INSTRUCTION);
    }

    @Test
    @Timeout(30)
    void aServerFailureOnTranscriptionsIsAFailureOfThatRecordingNotAFallback() {
        transcriptions(503, "{\"error\":{\"message\":\"overloaded\"}}");
        chat("쓰이면 안 된다");

        DictationService.Result result = service.transcribe(config("vllm", "whisper-" + base),
                DictationService.Wire.TRANSCRIPTION_THEN_CHAT, AUDIO, "audio/webm", false);

        assertThat(result).isInstanceOf(DictationService.Failed.class);
        assertThat(hitsOf("/v1/chat/completions")).isZero();
    }
}
