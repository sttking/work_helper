package com.daquv.quviagent.llm.gemini;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.fixture.RefusingPort;
import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llm.common.ModelInfo;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.sun.net.httpserver.HttpServer;

/**
 * Purpose: boundary — 한 주소와 키 아래의 모델은 저마다 자기 이름으로 불린다: 생성·stream·토큰 세기가 같은 규칙이고, 닿지 못한 서버의
 * 다음 후보가 다른 꼴로 적혀 있어도 같은 모델을 부른다. v1beta 목록을 열지 않는 gateway 에서는 {@code /v1/models} 를 읽는다.
 *
 * Rule: LLM-I30
 */
class GeminiModelByNameTest {

    private static final String ANSWER = "{\"candidates\":[{\"content\":{\"role\":\"model\",\"parts\":[{\"text\":\"ok\"}]},"
            + "\"finishReason\":\"STOP\"}]}";

    private final List<String> uris = new CopyOnWriteArrayList<>();
    private final LlmRequest request = LlmRequest.builder().messages(List.of(LlmMessage.user("hello"))).build();
    private HttpServer server;
    private String root;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            String uri = exchange.getRequestURI().toString();
            // 닿지 못한 서버가 있으면 다른 후보의 상태를 따로 묻는다
            if (!uri.equals("/health")) {
                uris.add(uri);
            }
            String reply = uri.contains(":countTokens") ? "{\"totalTokens\":7}"
                    : uri.contains(":streamGenerateContent") ? "data: " + ANSWER + "\n\n"
                    : uri.contains(":generateContent") ? ANSWER
                    : uri.equals("/v1/models") ? "{\"data\":[{\"id\":\"models/gemini-b\"}]}" : "";
            byte[] bytes = reply.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(reply.isEmpty() ? 404 : 200, bytes.length == 0 ? -1 : bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        root = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void modelsOfOneAddressAreEachCalledByTheirOwnName() {
        String url = root + "/v1beta/models/gemini-a:generateContent";
        client(url, "gemini-a").callModelStructured(request, null, null).join();
        client(url, "gemini-b").callModelStructured(request, null, null).join();
        client(url, "gemini-b").callModelStructuredStream(request, chunk -> { }, null, null).join();
        client(url, "gemini-b").countInputTokens(request);

        assertThat(uris).containsExactly("/v1beta/models/gemini-a:generateContent",
                "/v1beta/models/gemini-b:generateContent", "/v1beta/models/gemini-b:streamGenerateContent?alt=sse",
                "/v1beta/models/gemini-b:countTokens");
    }

    @Test
    void theNextServerIsAskedForTheSameModelWhateverFormItIsWrittenIn() {
        String down = "http://127.0.0.1:" + RefusingPort.take();
        client(down + ", " + root + "/v1beta/models/gemini-a:generateContent", "gemini-b")
                .callModelStructuredStream(request, chunk -> { }, null, null).join();

        assertThat(uris).containsExactly("/v1beta/models/gemini-b:streamGenerateContent?alt=sse");
    }

    @Test
    void aGatewayWithoutTheNativeListIsReadFromItsCommonList() {
        assertThat(client(root, "gemini-b").fetchModels(Duration.ofSeconds(5))).extracting(ModelInfo::id)
                .containsExactly("gemini-b");
        assertThat(uris).containsExactly("/v1beta/models?pageSize=1000", "/v1/models");
    }

    private static GeminiClient client(String url, String model) {
        return new GeminiClient(LlmConfig.builder().url(url).modelName(model).modelType("gemini").temperature(0.1)
                .maxTokens(256).thinkingBudget(0).verbosity("").effortLevel("").apiKey("k").jsonKeyFile("").build(),
                new LlmHttpTransport());
    }
}
