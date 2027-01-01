package com.daquv.quviagent.llm;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.daquv.quviagent.llm.common.DecisionAnswers;
import com.daquv.quviagent.llm.common.DecisionAsk;
import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.offset;

/**
 * Purpose: boundary — a Provider Decision is one shared input and named questions sent to the provider's decisions API,
 * not to its generation endpoint and not under the node's model: OpenAI {@code POST /v1/decisions} with
 * {@code gpt-6-luna}, a {@code questions} array of {@code predicate} (the yes and no meanings folded into the
 * instructions) and {@code choice} (named {@code choices} with descriptions); Gemini {@code POST /v1beta/decisions} with
 * {@code gemini-decision-1}, a {@code questions} map of {@code noul} (yes and no meanings as criteria) and {@code choice}
 * (options as criteria), the API key in its header. Both answers come back as each question's probability per choice,
 * a yes-or-no question as {@code true} and {@code false}; a refused or unknown answer is left out. Only gpt, and gemini
 * on an API key, offer it.
 *
 * Rule: DN-C6
 */
class ProviderDecisionWireTest {

    private record Received(String path, Map<String, String> headers, String body) {}

    private static final String KEY = "test-key-3c1d";

    private final List<Received> received = new CopyOnWriteArrayList<>();
    private final ObjectMapper objectMapper = new ObjectMapper();
    private HttpServer server;
    private String base;
    private volatile String reply = "{}";

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::respond);
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    @Timeout(30)
    void openAiTakesPredicatesAndChoicesUnderItsDecisionModel() throws Exception {
        reply = """
                {"answers": [
                  {"type": "predicate", "name": "c0", "probability": 0.8},
                  {"type": "choice", "name": "decision", "choice": "cause", "confidence": 0.7,
                   "probabilities": [{"value": "cause", "probability": 0.7}, {"value": "trend", "probability": 0.3}]},
                  {"type": "refusal", "name": "c1"}
                ]}""";

        DecisionAnswers answers = client("gpt", base + "/v1/responses").decideByProvider(ask(), Duration.ofSeconds(5));

        Received sent = received.get(0);
        assertThat(sent.path()).isEqualTo("/v1/decisions");
        assertThat(sent.headers().get("authorization")).isEqualTo("Bearer " + KEY);
        JsonNode body = objectMapper.readTree(sent.body());
        assertThat(body.path("model").asText()).isEqualTo("gpt-6-luna");
        assertThat(body.path("input").asText()).isEqualTo("shared input");
        JsonNode yesNo = body.path("questions").path(0);
        assertThat(yesNo.path("type").asText()).isEqualTo("predicate");
        assertThat(yesNo.path("name").asText()).isEqualTo("c0");
        assertThat(yesNo.path("instructions").asText()).isEqualTo("Is it needed?\nTrue: needed\nFalse: not needed");
        JsonNode choice = body.path("questions").path(2);
        assertThat(choice.path("type").asText()).isEqualTo("choice");
        assertThat(choice.path("choices").path(1).path("value").asText()).isEqualTo("trend");
        assertThat(choice.path("choices").path(1).path("description").asText()).isEqualTo("how it moves");

        assertThat(answers.of("c0")).containsEntry("true", 0.8);
        assertThat(answers.of("c0").get("false")).isCloseTo(0.2, offset(1e-9));
        assertThat(answers.pick("decision")).isEqualTo("cause");
        assertThat(answers.of("c1")).as("a refusal is no answer").isNull();
    }

    @Test
    @Timeout(30)
    void geminiTakesNoulAndChoiceQuestionsByNameWithTheKeyInItsHeader() throws Exception {
        reply = """
                {"answers": {
                  "c0": {"type": "noul", "noul": 0.99, "confidence": 0.99},
                  "c1": {"type": "noul", "noul": 0.01, "confidence": 0.99},
                  "decision": {"type": "choice", "choice": "trend", "confidence": 0.6,
                               "probabilities": {"cause": 0.4, "trend": 0.6}}
                }}""";

        DecisionAnswers answers = client("gemini", base + "/v1beta/models/gemini-x:generateContent")
                .decideByProvider(ask(), Duration.ofSeconds(5));

        Received sent = received.get(0);
        assertThat(sent.path()).isEqualTo("/v1beta/decisions");
        assertThat(sent.headers().get("x-goog-api-key")).isEqualTo(KEY);
        JsonNode body = objectMapper.readTree(sent.body());
        assertThat(body.path("model").asText()).isEqualTo("gemini-decision-1");
        JsonNode yesNo = body.path("questions").path("c0");
        assertThat(yesNo.path("type").asText()).isEqualTo("noul");
        assertThat(yesNo.path("criteria").path("true_description").asText()).isEqualTo("needed");
        JsonNode choice = body.path("questions").path("decision");
        assertThat(choice.path("type").asText()).isEqualTo("choice");
        assertThat(choice.path("criteria").path("cause").asText()).isEqualTo("why it changed");

        assertThat(answers.of("c0")).containsEntry("true", 0.99);
        assertThat(answers.of("c1")).containsEntry("true", 0.01);
        assertThat(answers.pick("decision")).isEqualTo("trend");
    }

    @Test
    void onlyGptAndGeminiOnAnApiKeyOfferIt() {
        assertThat(client("gpt", base + "/v1").supportsProviderDecisions()).isTrue();
        assertThat(client("gemini", base + "/v1beta/models/gemini-x:generateContent").supportsProviderDecisions())
                .isTrue();
        LlmClient claude = client("claude", base + "/v1/messages");
        assertThat(claude.supportsProviderDecisions()).isFalse();
        assertThatThrownBy(() -> claude.decideByProvider(ask(), Duration.ofSeconds(5)))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThat(received).as("nothing is sent where there is no decisions API").isEmpty();
    }

    private static DecisionAsk ask() {
        Map<String, String> yesNo = Map.of(DecisionAsk.TRUE, "needed", DecisionAsk.FALSE, "not needed");
        Map<String, String> options = new LinkedHashMap<>();
        options.put("cause", "why it changed");
        options.put("trend", "how it moves");
        return new DecisionAsk("shared input", List.of(
                new DecisionAsk.Question("c0", DecisionAsk.Type.YES_NO, "Is it needed?", yesNo),
                new DecisionAsk.Question("c1", DecisionAsk.Type.YES_NO, "Is it needed?", yesNo),
                new DecisionAsk.Question("decision", DecisionAsk.Type.CHOICE, "What does it ask for?", options)));
    }

    private LlmClient client(String type, String url) {
        return new LlmClient(LlmConfig.builder().url(url).modelName("node-model").modelType(type).temperature(0.1)
                .maxTokens(256).thinkingBudget(0).verbosity("").effortLevel("").apiKey(KEY).jsonKeyFile("").build(),
                new LlmHttpTransport());
    }

    private void respond(HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        Map<String, String> headers = new LinkedHashMap<>();
        exchange.getRequestHeaders().forEach((k, v) -> headers.put(k.toLowerCase(), v.get(0)));
        received.add(new Received(exchange.getRequestURI().getPath(), headers, body));
        byte[] bytes = reply.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
