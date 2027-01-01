package com.daquv.quviagent.llm.gpt;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Supplier;

import lombok.extern.slf4j.Slf4j;

import com.daquv.quviagent.llm.common.CustomHeaders;
import com.daquv.quviagent.llm.common.DecisionAnswers;
import com.daquv.quviagent.llm.common.DecisionAsk;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.StreamChunk;
import com.daquv.quviagent.llm.common.AbstractLlmProvider;
import com.daquv.quviagent.llm.common.LlmException;
import com.daquv.quviagent.llm.common.LlmFailures;
import com.daquv.quviagent.llm.common.LlmHttpClient;
import com.daquv.quviagent.llm.common.LlmResponseParseException;
import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llm.common.ModelInfo;
import com.daquv.quviagent.llm.common.ModelListParser;
import com.daquv.quviagent.llm.common.OpenAiUrlNormalizer;
import com.daquv.quviagent.llm.common.SseEvent;
import com.daquv.quviagent.llm.common.SseEventParser;
import com.daquv.quviagent.llm.util.LlmAsync;
import static com.daquv.quviagent.llm.common.LlmBodyLog.bodyLength;

/** {@code modelType=gpt} — OpenAI Responses API. Chat Completions 만 말하는 OpenAI 호환 서버는 vllm 으로 붙는다. */
@Slf4j
public class GptClient extends AbstractLlmProvider {

    private final LlmHttpClient httpClient;
    private final GptRequestBuilder requestBuilder;
    private final GptResponseParser responseParser;
    private final GptDecisionRequestBuilder decisionRequestBuilder;
    private final GptDecisionResponseParser decisionResponseParser;

    public GptClient(LlmConfig llmConfig, LlmHttpTransport transport) {
        super(llmConfig);
        this.httpClient = new LlmHttpClient(transport, transport.signerFor(llmConfig))
                .withEndpoints(llmConfig.getUrlSpec(),
                        List.of(OpenAiUrlNormalizer::responses, OpenAiUrlNormalizer::models,
                                OpenAiUrlNormalizer::decisions));
        this.requestBuilder = new GptRequestBuilder(objectMapper);
        this.responseParser = new GptResponseParser(objectMapper);
        this.decisionRequestBuilder = new GptDecisionRequestBuilder();
        this.decisionResponseParser = new GptDecisionResponseParser();
    }

    @Override
    public CompletableFuture<LlmResponse> callModelStructured(LlmRequest request, String generationId, String workflowId) {
        log.info("GPT API call started - model: {}", llmConfig.getModelName());
        return withProfiling("GPT", workflowId, call(() -> {
            String body = toJson(requestBuilder.build(llmConfig, request, false));
            String responseBody = httpClient.post(url(), body,
                    CustomHeaders.applyCacheKey(headers(false), llmConfig, request.getCacheKey()));
            log.debug("GPT HTTP response length: {}", bodyLength(responseBody));
            try {
                LlmResponse response = responseParser.parse(objectMapper.readTree(responseBody), responseBody);
                ResponsesOutputItems.tag(response, llmConfig.getModelName());
                return response;
            } catch (LlmException e) {
                throw e;
            } catch (JsonProcessingException e) {
                // 파서가 같은 응답을 거절할 때와 같은 종류로 — 호출하는 쪽은 종류로 복구를 가른다.
                throw new LlmResponseParseException("GPT 응답 해석 실패: " + e.getMessage(), "GPT", e);
            } catch (Exception e) {
                throw new RuntimeException("GPT 응답 해석 실패: " + e.getMessage(), e);
            }
        }));
    }

    @Override
    public CompletableFuture<LlmResponse> callModelStructuredStream(LlmRequest request,
            Consumer<StreamChunk> onChunk, String generationId, String workflowId) {
        log.info("GPT API stream call started - model: {}", llmConfig.getModelName());
        return withProfiling("GPT", workflowId, call(() -> {
            String body = toJson(requestBuilder.build(llmConfig, request, true));
            Map<String, String> headers = CustomHeaders.applyCacheKey(headers(true), llmConfig, request.getCacheKey());

            GptStreamAccumulator acc = new GptStreamAccumulator(objectMapper, responseParser, onChunk);
            SseEventParser parser = new SseEventParser((SseEvent event) -> {
                if (!event.isDone() && event.getData() != null && !event.getData().isEmpty()) {
                    acc.feed(event.getData());
                }
            });
            httpClient.postStream(url(), body, headers, parser::feedLine);
            parser.finish();

            LlmResponse response = acc.finish();
            ResponsesOutputItems.tag(response, llmConfig.getModelName());
            log.info("GPT stream response: content={} chars, toolCalls={}",
                    bodyLength(response.getContent()),
                    response.hasToolCalls() ? response.getToolCalls().size() : 0);
            return response;
        }));
    }

    /** OpenAI Decisions API — node 의 모델이 아니라 판정 모델({@link GptDecisionRequestBuilder#MODEL})로 묻는다. */
    @Override
    public DecisionAnswers decide(DecisionAsk ask, Duration timeout) {
        long started = System.nanoTime();
        String body = toJson(decisionRequestBuilder.build(ask));
        String responseBody = httpClient.post(OpenAiUrlNormalizer.decisions(llmConfig.getUrl()), body, headers(false),
                timeout);
        try {
            return new DecisionAnswers(decisionResponseParser.parse(objectMapper.readTree(responseBody)),
                    (System.nanoTime() - started) / 1_000_000);
        } catch (JsonProcessingException e) {
            throw new LlmResponseParseException("GPT 판정 응답 해석 실패: " + e.getMessage(), "GPT", e);
        }
    }

    @Override
    public boolean supportsDecisions() {
        return true;
    }

    @Override
    public int maxDecisionQuestions() {
        return 400;
    }

    private CompletableFuture<LlmResponse> call(Supplier<LlmResponse> body) {
        return LlmAsync.supplyAsync(body)
                .exceptionally(throwable -> {
                    throw LlmFailures.translate("GPT API call failed", "GPT API 호출 실패: ", throwable);
                });
    }

    private String url() {
        return OpenAiUrlNormalizer.responses(llmConfig.getUrl());
    }

    private String toJson(Map<String, Object> body) {
        try {
            return objectMapper.writeValueAsString(body);
        } catch (Exception e) {
            throw new RuntimeException("GPT 요청 직렬화 실패: " + e.getMessage(), e);
        }
    }

    // custom header 보다 먼저 넣어 그쪽이 덮을 수 있게 둔다.
    private Map<String, String> headers(boolean streaming) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type", "application/json");
        if (llmConfig.getApiKey() != null && !llmConfig.getApiKey().isEmpty()) {
            headers.put("Authorization", "Bearer " + llmConfig.getApiKey());
        }
        if (streaming) {
            headers.put("Accept", "text/event-stream");
        }
        return CustomHeaders.apply(headers, llmConfig);
    }

    /**
     * OpenAI {@code GET /v1/models} — 모델 id 목록. 연결 테스트가 URL·API key 를 토큰 없이
     * 검증하고, 설정 모델명이 이 목록에 있으면 거기서 판정을 끝내는 데 쓴다.
     *
     * <p>이 응답에는 토큰 한도가 없어 {@link #supportsContextWindowFetch()} 는 계속 false 다
     * (목록은 되지만 context window 는 못 얻는 유일한 provider).
     */
    @Override
    public List<ModelInfo> fetchModels(Duration timeout) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Accept", "application/json");
        if (llmConfig.getApiKey() != null && !llmConfig.getApiKey().isEmpty()) {
            headers.put("Authorization", "Bearer " + llmConfig.getApiKey());
        }
        CustomHeaders.apply(headers, llmConfig);
        return ModelListParser.openAiStyle(objectMapper,
                httpClient.get(OpenAiUrlNormalizer.models(llmConfig.getUrl()), headers, timeout));
    }

    @Override
    public boolean supportsModelListing() {
        return true;
    }
}
