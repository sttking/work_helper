package com.daquv.quviagent.llm.common;

import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import com.daquv.quviagent.fixture.RefusingPort;
import com.daquv.quviagent.llm.egress.EndpointHealth;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.gpt.GptClient;
import com.daquv.quviagent.llm.vllm.VllmClient;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — LLM 호출이 서버를 죽은 것으로 표시하는 것은 서버에 닿지 못했을 때뿐이다. 응답을 읽다가 연결이 끊긴 것은 서버가
 * 일하다 끊긴 것일 수 있어 표시하지 않는다. 서버에 닿지 못한 호출은 같은 호출 안에서 그 LLM 설정에 적힌 다음 후보로만 가고, 후보마다
 * bare host·…/v1 처럼 적은 형태가 달라도 그 후보의 표준 endpoint 로 간다. 이중화 주소로 적은 LLM 설정의 캐시 키는 failover 로 바뀌지
 * 않는다.
 *
 * Rule: ET-I7, LLM-I1
 */
class LlmHttpClientEndpointObservationTest {

    private final LlmHttpClient client = new LlmHttpClient(new LlmHttpTransport(), LlmHttpClient.Options.DEFAULT
            .withVersion(HttpClient.Version.HTTP_1_1).withConnectTimeout(Duration.ofSeconds(2))
            .withRequestTimeout(Duration.ofSeconds(5)));

    @Test
    void aConnectionCutWhileReadingTheStream_doesNotMarkTheServerDead() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            // 길이를 약속하고 일부만 보낸 채 끊는다
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, 1000);
            exchange.getResponseBody().write("data: {}\n".getBytes());
            exchange.getResponseBody().flush();
            exchange.close();
        });
        server.start();
        try {
            String live = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1/chat/completions";
            String other = "http://other-llm.invalid:8000/v1/chat/completions";
            EndpointHealth.shared().order(List.of(live, other));

            assertThatThrownBy(() -> client.postStream(live, "{}", Map.of("Content-Type", "application/json"), line -> { }))
                    .isInstanceOf(RuntimeException.class);

            assertThat(EndpointHealth.shared().isUp(live)).isTrue();
        } finally {
            server.stop(0);
        }
    }

    @Test
    void aServerThatCannotBeReached_isMarkedDead() throws Exception {
        int closedPort = RefusingPort.take();
        String down = "http://127.0.0.1:" + closedPort + "/v1/chat/completions";
        EndpointHealth.shared().order(List.of(down, "http://standby-llm.invalid:8000/v1/chat/completions"));

        assertThatThrownBy(() -> client.post(down, "{}", Map.of("Content-Type", "application/json")))
                .isInstanceOf(RuntimeException.class);

        assertThat(EndpointHealth.shared().isUp(down)).isFalse();
    }

    @Test
    void aCallThatCannotReachItsServer_goesToTheNextListedServerWithinTheSameCall() throws Exception {
        int closedPort = RefusingPort.take();
        HttpServer server = answeringServer();
        try {
            String down = "http://127.0.0.1:" + closedPort + "/v1";
            String live = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";

            String body = client.withEndpoints(down + ", " + live)
                    .post(down + "/chat/completions", "{}", Map.of("Content-Type", "application/json"));

            assertThat(body).isEqualTo("{\"ok\":true}");
            assertThat(EndpointHealth.shared().isUp(down)).isFalse();
        } finally {
            server.stop(0);
        }
    }

    @Test
    void aCallThatCannotReachItsServer_goesToTheNextServersStandardEndpoint_whateverFormEachServerWasWrittenIn()
            throws Exception {
        HttpServer server = answeringServer();
        try {
            String live = "http://127.0.0.1:" + server.getAddress().getPort();
            LlmHttpTransport transport = new LlmHttpTransport();

            LlmConfig vllm = LlmConfig.builder().url("http://127.0.0.1:" + RefusingPort.take() + "/v1, " + live)
                    .modelName("m").modelType("vllm").build();
            assertThat(new VllmClient(vllm, transport).fetchModels(Duration.ofSeconds(5)))
                    .extracting(ModelInfo::id).containsExactly("m");

            LlmConfig gpt = LlmConfig.builder().url("http://127.0.0.1:" + RefusingPort.take() + ", " + live + "/v1")
                    .modelName("m").modelType("gpt").build();
            assertThat(new GptClient(gpt, transport).fetchModels(Duration.ofSeconds(5)))
                    .extracting(ModelInfo::id).containsExactly("m");

            String down = "http://127.0.0.1:" + RefusingPort.take() + "/v1/chat/completions";
            String body = client.withEndpoints(down + ", " + live, List.of(OpenAiUrlNormalizer::chatCompletions))
                    .post(OpenAiUrlNormalizer.chatCompletions(down), "{}", Map.of("Content-Type", "application/json"));
            assertThat(body).isEqualTo("{\"ok\":true}");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void aCallThatCannotReachItsServer_isNotSentToAServerListedOnlyByAnotherSetting() throws Exception {
        int closedPort = RefusingPort.take();
        HttpServer server = answeringServer();
        try {
            String down = "http://127.0.0.1:" + closedPort;
            String live = "http://127.0.0.1:" + server.getAddress().getPort();
            // 다른 기능(SQL Proxy 등)이 같은 서버를 이중화로 적었다 — LLM 설정은 down 하나만 적었다
            EndpointHealth.shared().order(List.of(down, live));

            assertThatThrownBy(() -> client.withEndpoints(down + "/v1")
                    .post(down + "/v1/chat/completions", "{}", Map.of("Content-Type", "application/json")))
                    .isInstanceOf(RuntimeException.class);
        } finally {
            server.stop(0);
        }
    }

    private static HttpServer answeringServer() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            byte[] answer = "{\"ok\":true}".getBytes();
            exchange.sendResponseHeaders(200, answer.length);
            exchange.getResponseBody().write(answer);
            exchange.close();
        });
        server.createContext("/v1/models", exchange -> {
            byte[] answer = "{\"data\":[{\"id\":\"m\"}]}".getBytes();
            exchange.sendResponseHeaders(200, answer.length);
            exchange.getResponseBody().write(answer);
            exchange.close();
        });
        server.start();
        return server;
    }

    @Test
    void theModelKeyOfAnLlmSetting_doesNotChangeWhenTheServerChanges() {
        String spec = "http://key-1.invalid:8000/v1, http://key-2.invalid:8000/v1";
        LlmConfig config = LlmConfig.builder().url(spec).modelName("m").modelType("vllm").build();
        String key = config.modelKey();
        // 호출이 주소를 읽는 순간 후보가 등록된다
        assertThat(config.getUrl()).isEqualTo("http://key-1.invalid:8000/v1");

        EndpointHealth.shared().reportFailure("http://key-1.invalid:8000/v1");

        assertThat(config.getUrl()).isEqualTo("http://key-2.invalid:8000/v1");
        assertThat(config.modelKey()).isEqualTo(key);
        assertThat(key).contains(spec);
    }
}
