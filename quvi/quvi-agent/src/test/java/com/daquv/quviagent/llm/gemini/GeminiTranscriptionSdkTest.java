package com.daquv.quviagent.llm.gemini;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.content.AudioPart;
import com.daquv.quviagent.llm.dto.content.TextPart;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.genai.Client;
import com.google.genai.types.GenerateContentResponse;
import com.google.genai.types.HttpOptions;
import com.sun.net.httpserver.HttpServer;

/**
 * Purpose: boundary — Service Account·ADC 연결이 쓰는 SDK 도 받아쓰기 전용 모델에 API key 연결과 같은 본문을 보내고 같은 글을 읽는다.
 * 이 SDK 의 설정 type 에는 받아쓰기 설정이 없어, 합쳐진 본문은 실제로 보내 봐야 보인다.
 */
class GeminiTranscriptionSdkTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    @Timeout(30)
    void theSdkSendsTheSameBodyAsTheHttpPath() throws Exception {
        LlmConfig config = LlmConfig.builder().modelName("gemini-3.5-transcribe").modelType("gemini")
                .temperature(0.0).maxTokens(1024).jsonKeyFile("/keys/sa.json").build();
        LlmRequest request = LlmRequest.builder().messages(List.of(LlmMessage.userMultimodal(List.of(
                new AudioPart("audio/webm", new byte[]{1, 2, 3}), TextPart.of("받아써라"))))).build();
        AtomicReference<String> sent = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            sent.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] bytes = ("{\"candidates\":[{\"content\":{\"role\":\"model\",\"parts\":[{\"text\":\"배포 상태\"}]},"
                    + "\"finishReason\":\"STOP\"}]}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
        try (Client client = Client.builder().apiKey("test-key").httpOptions(HttpOptions.builder()
                .baseUrl("http://127.0.0.1:" + server.getAddress().getPort()).build()).build()) {
            GenerateContentResponse response = client.models.generateContent(config.getModelName(),
                    GeminiSdkDelegate.convertMessages(GeminiTranscription.messages(request)),
                    GeminiSdkDelegate.transcriptionConfig(request));

            JsonNode overHttp = mapper.valueToTree(new GeminiRequestBuilder().buildStructuredRequest(config, request));
            assertThat(mapper.readTree(sent.get())).isEqualTo(overHttp);
            assertThat(new GeminiResponseParser(mapper).parseTranscription(response.toJson()).getContent())
                    .isEqualTo("배포 상태");
        } finally {
            server.stop(0);
        }
    }
}
