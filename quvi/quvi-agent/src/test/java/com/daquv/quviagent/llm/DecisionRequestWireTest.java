package com.daquv.quviagent.llm;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.CopyOnWriteArrayList;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.daquv.quviagent.llm.config.LlmSettings;
import com.daquv.quviagent.llm.config.RegisteredCredentials;
import com.daquv.quviagent.llm.common.CapturedState;
import com.daquv.quviagent.llm.common.DecisionHeadWeights;
import com.daquv.quviagent.llm.common.DecisionReply;
import com.daquv.quviagent.llm.common.DecodingProcessorSupport;
import com.daquv.quviagent.llm.common.LinkingReply;
import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.config.LlmConfigFactory;
import com.daquv.quviagent.llm.vllm.VllmClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: boundary — a decision request is a text completion of the prompt drawn up to the answer slot, carrying
 * {@code {"decision": {"labels", "head"?}, "capture"?}} as one JSON string under the decoding processor's extra argument,
 * with room for the spelled probabilities. The processor answers {@code A=0.0015,B=0.9944,C=0.0041} in label order, or
 * {@code skipped}; anything else (a server without the processor) is not a decision. A head travels as base64
 * little-endian float32, and the hidden state a capture left is read back from {@code GET /quvllm/capture/{id}} at the
 * server root in the same encoding. A Training Run's request for hidden states at prompt positions carries the byte
 * offsets and a capture id, asks for one token and a cache salt of its own, and its rows come back in the order asked. A
 * Linking judgment is one request and nothing is read back: it carries the offsets, the Threshold and the head under
 * {@code linking}, the salt it was given and room for the picks, and its reply {@code quvllm/1 0=0.91,2=0.55} names the
 * picked positions in the order asked; one the server skipped because the cache held a position is sent once more with
 * a salt of its own, and a reply that is cut, out of order, out of range or not the processor's is no judgment.
 *
 * Rule: DN-C1, DN-C2, DN-C5
 */
class DecisionRequestWireTest {

    private record Received(String method, String path, String body) {}

    private final List<Received> received = new CopyOnWriteArrayList<>();
    private final List<LlmConfig> used = new ArrayList<>();
    private final ObjectMapper objectMapper = new ObjectMapper();
    private HttpServer server;
    private String baseUrl;
    private volatile String completionText = "A=0.0015,B=0.9944,C=0.0041";
    private volatile String finishReason = "stop";
    private volatile int positionRows = 2;
    private final Deque<String> completionTexts = new ConcurrentLinkedDeque<>();

    @TempDir
    Path tempDir;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::respond);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
        used.forEach(DecodingProcessorSupport::forget);
    }

    @Test
    @Timeout(30)
    void aDecisionIsATextCompletionCarryingLabelsHeadAndCapture() throws Exception {
        DecisionHeadWeights head = new DecisionHeadWeights(2, List.of("A", "B", "C"),
                new float[] {1, 2, 3, 4, 5, 6}, new double[] {0, 0, 3}, new float[] {0.5f, -0.5f},
                new float[] {1, 2});

        Optional<DecisionReply> reply = client(baseUrl + "/v1").decide("harmony", "system text", "user text",
                List.of("A", "B", "C"), head.payload(), "dt-1-2-1", Duration.ofSeconds(10));

        assertThat(reply).isPresent();
        assertThat(reply.get().skipped()).isFalse();
        assertThat(reply.get().probabilities()).containsExactly(Map.entry("A", 0.0015), Map.entry("B", 0.9944),
                Map.entry("C", 0.0041));
        assertThat(reply.get().pick()).isEqualTo("B");

        Received sent = received.get(0);
        assertThat(sent.method()).isEqualTo("POST");
        assertThat(sent.path()).isEqualTo("/v1/completions");
        JsonNode body = objectMapper.readTree(sent.body());
        assertThat(body.path("prompt").asText()).endsWith("<|start|>assistant<|channel|>final<|message|>");
        assertThat(body.path("max_tokens").asInt()).as("K=3 spells about 26 tokens").isGreaterThanOrEqualTo(40);
        assertThat(body.path("temperature").asDouble()).isEqualTo(0.0);
        JsonNode xargs = body.path("vllm_xargs").path("quvi_value_penalty");
        assertThat(xargs.isTextual()).as("vLLM takes only flat extra arguments").isTrue();
        JsonNode payload = objectMapper.readTree(xargs.asText());
        assertThat(payload.path("capture").asText()).isEqualTo("dt-1-2-1");
        JsonNode decision = payload.path("decision");
        assertThat(decision.path("labels").toString()).isEqualTo("[\"A\",\"B\",\"C\"]");
        assertThat(decision.path("head").path("dim").asInt()).isEqualTo(2);
        assertThat(decision.path("head").path("b").toString()).isEqualTo("[0.0,0.0,3.0]");
        assertThat(DecisionHeadWeights.decode(decision.path("head").path("A").asText()))
                .containsExactly(1, 2, 3, 4, 5, 6);
        assertThat(DecisionHeadWeights.decode(decision.path("head").path("scale").asText())).containsExactly(1, 2);
    }

    @Test
    @Timeout(30)
    void withoutAHeadTheLabelsAloneAreSent() throws Exception {
        client(baseUrl).decide("qwen3_xml", "s", "u", List.of("A", "B"), null, null, Duration.ofSeconds(10));

        JsonNode payload = objectMapper.readTree(objectMapper.readTree(received.get(0).body())
                .path("vllm_xargs").path("quvi_value_penalty").asText());
        assertThat(payload.has("capture")).isFalse();
        assertThat(payload.path("decision").has("head")).isFalse();
    }

    @Test
    @Timeout(30)
    void skippedOrAnyOtherTextIsNotADecision() throws Exception {
        for (String text : List.of("skipped", "The answer is B", "A=0.1,B=0.9", "A=x,B=0.2,C=0.3", "")) {
            completionText = text;
            DecisionReply reply = client(baseUrl).decide("harmony", "s", "u", List.of("A", "B", "C"), null, null,
                    Duration.ofSeconds(10)).orElseThrow();
            assertThat(reply.skipped()).as(text).isTrue();
            assertThat(reply.pick()).isNull();
        }
    }

    @Test
    @Timeout(30)
    void anUnknownModelFormatSendsNothing() throws Exception {
        assertThat(client(baseUrl).decide(null, "s", "u", List.of("A", "B"), null, null, Duration.ofSeconds(10)))
                .isEmpty();
        assertThat(received).isEmpty();
    }

    @Test
    @Timeout(30)
    void theCaptureIsReadFromTheServerRoot() throws Exception {
        Optional<CapturedState> state = client(baseUrl + "/v1/chat/completions").fetchCapture("dt-1-2-1",
                Duration.ofSeconds(10));

        assertThat(received.get(0).method()).isEqualTo("GET");
        assertThat(received.get(0).path()).isEqualTo("/quvllm/capture/dt-1-2-1");
        assertThat(state).isPresent();
        assertThat(state.get().h()).containsExactly(0.25f, -1.5f, 3.0f);
        assertThat(state.get().labelLogits()).as("the label logits the processor saw at the answer slot")
                .containsExactly(1.5, -2.0, 0.25);
    }

    @Test
    @Timeout(30)
    void hiddenStatesAtPromptPositionsAreOneRequestAndRowsInTheOrderAsked() throws Exception {
        Optional<CapturedState> state = client(baseUrl + "/v1").readPositions("prompt text", List.of(11, 25),
                "sl-1", Duration.ofSeconds(10));

        Received sent = received.get(0);
        assertThat(sent.method()).isEqualTo("POST");
        assertThat(sent.path()).isEqualTo("/v1/completions");
        JsonNode body = objectMapper.readTree(sent.body());
        assertThat(body.path("max_tokens").asInt()).isEqualTo(1);
        assertThat(body.path("cache_salt").asText()).as("a cached token has no hidden state to read").isEqualTo("sl-1");
        JsonNode payload = objectMapper.readTree(body.path("vllm_xargs").path("quvi_value_penalty").asText());
        assertThat(payload.path("capture").asText()).isEqualTo("sl-1");
        assertThat(payload.path("positions").toString()).isEqualTo("[11,25]");
        assertThat(payload.has("decision")).isFalse();
        assertThat(received.get(1).path()).isEqualTo("/quvllm/capture/sl-1");
        assertThat(state).isPresent();
        assertThat(state.get().positions().h()).hasDimensions(2, 3);
        assertThat(state.get().positions().h()[0]).containsExactly(1f, 2f, 3f);
        assertThat(state.get().positions().h()[1]).containsExactly(4f, 5f, 6f);
        assertThat(state.get().positions().ends()).containsExactly(11, 27);
    }

    @Test
    @Timeout(30)
    void aLinkingJudgmentIsOneRequestAndItsPicksComeInTheReply() throws Exception {
        completionText = "quvllm/1 0=0.91,2=0.55";
        DecisionHeadWeights head = new DecisionHeadWeights(1, List.of("Y", "N"), new float[] {1, -1},
                new double[] {0.5, 0}, new float[] {0}, new float[] {1});

        LinkingReply reply = client(baseUrl + "/v1").readLinking("prompt text", List.of(11, 25, 40), head.payload(),
                0.4, "quvi-salt", "quvi-abc", Duration.ofSeconds(10)).orElseThrow();

        assertThat(received).as("nothing is left on the server to read back").singleElement()
                .extracting(Received::path).isEqualTo("/v1/completions");
        JsonNode body = objectMapper.readTree(received.get(0).body());
        assertThat(body.path("cache_salt").asText()).isEqualTo("quvi-salt");
        assertThat(body.path("max_tokens").asInt()).isEqualTo(VllmClient.linkingMaxTokens(3));
        JsonNode payload = objectMapper.readTree(body.path("vllm_xargs").path("quvi_value_penalty").asText());
        assertThat(payload.path("positions").toString()).isEqualTo("[11,25,40]");
        assertThat(payload.path("linking").path("threshold").asDouble()).isEqualTo(0.4);
        assertThat(payload.path("linking").path("head").path("dim").asInt()).isEqualTo(1);
        assertThat(payload.path("linking").path("head").path("A").asText()).isEqualTo(
                DecisionHeadWeights.encode(new float[] {1, -1}));
        assertThat(payload.has("capture")).isFalse();
        assertThat(reply.picked()).containsExactly(Map.entry(0, 0.91), Map.entry(2, 0.55));
    }

    @Test
    @Timeout(30)
    void aJudgmentTheCacheSkippedIsSentOnceMoreWithASaltOfItsOwn() throws Exception {
        completionTexts.add("skipped");
        completionText = "quvllm/1 1=0.70";

        LinkingReply reply = client(baseUrl + "/v1").readLinking("prompt text", List.of(11, 25), Map.of(), 0.5,
                "quvi-salt", null, Duration.ofSeconds(10)).orElseThrow();

        assertThat(received).hasSize(2);
        String again = objectMapper.readTree(received.get(1).body()).path("cache_salt").asText();
        assertThat(again).as("the same text sent again is cached up to its slots").startsWith("quvi-salt-")
                .isNotEqualTo("quvi-salt");
        assertThat(reply.picked()).containsExactly(Map.entry(1, 0.70));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Y\nN", "quvllm/1 2=0.9", "quvllm/1 1=0.5,0=0.6", "quvllm/1 0=0.9,", "quvllm/1 0=1.5",
            "quvllm/1 0=0.9,1=0.", "skipped"})
    @Timeout(30)
    void aReplyThatIsNotTheProcessorsWholeAnswerIsNoJudgment(String text) throws Exception {
        completionText = text;
        finishReason = text.endsWith("0.") ? "length" : "stop";

        assertThatThrownBy(() -> client(baseUrl).readLinking("p", List.of(11, 25), Map.of(), 0.5, "s", null,
                Duration.ofSeconds(10))).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @Timeout(30)
    void positionRowsThatDoNotAddUpToTheirShapeAreRefused() throws Exception {
        positionRows = 1;

        assertThatThrownBy(() -> client(baseUrl).readPositions("p", List.of(11, 25),
                "sl-2", Duration.ofSeconds(10))).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @Timeout(30)
    void aReplyCutByMaxTokensIsNotADecision() throws Exception {
        completionText = "A=0.0015,B=0.9944,C=0.00";
        finishReason = "length";
        DecisionReply reply = client(baseUrl).decide("harmony", "s", "u", List.of("A", "B", "C"), null, null,
                Duration.ofSeconds(10)).orElseThrow();

        assertThat(reply.skipped()).isTrue();
    }

    private LlmClient client(String url) throws IOException {
        LlmConfig config = RegisteredCredentials.config(LlmSettings.builder()
                .llmModelType("vllm")
                .llmModelName("openai/gpt-oss-120b")
                .llmUrl(url)
                .llmStreaming(false)
                .build(), "{\"credentials\":{\"vllm\":{\"type\":\"none\"}}}");
        used.add(config);
        return new LlmClient(config, new LlmHttpTransport());
    }

    private void respond(HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        String path = exchange.getRequestURI().getPath();
        received.add(new Received(exchange.getRequestMethod(), path, body));
        String reply = path.startsWith("/quvllm/capture/")
                ? objectMapper.writeValueAsString(Map.of("id", "dt-1-2-1", "dim", 3,
                        "h", DecisionHeadWeights.encode(new float[] {0.25f, -1.5f, 3.0f}),
                        "labelLogits", List.of(1.5, -2.0, 0.25),
                        "positions", Map.of("dim", 3, "tokens", List.of(4, 9), "ends", List.of(11, 27),
                                "h", DecisionHeadWeights.encode(Arrays.copyOf(
                                        new float[] {1, 2, 3, 4, 5, 6}, positionRows * 3)))))
                : objectMapper.writeValueAsString(Map.of("choices", List.of(Map.of("index", 0,
                        "text", completionTexts.isEmpty() ? completionText : completionTexts.poll(),
                        "finish_reason", finishReason))));
        byte[] bytes = reply.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
