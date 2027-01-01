package com.daquv.quviagent.llm.openrouter;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import lombok.extern.slf4j.Slf4j;

import com.daquv.quviagent.llm.common.BodyOverrides;
import com.daquv.quviagent.llm.common.CustomHeaders;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.StreamChunk;
import com.daquv.quviagent.llm.dto.VllmResponseDto;
import com.daquv.quviagent.llm.common.AbstractLlmProvider;
import com.daquv.quviagent.llm.common.LlmFailures;
import com.daquv.quviagent.llm.common.LlmHttpClient;
import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llm.common.ModelInfo;
import com.daquv.quviagent.llm.common.ModelListParser;
import com.daquv.quviagent.llm.common.OpenAiStreamAccumulator;
import com.daquv.quviagent.llm.common.OpenAiUrlNormalizer;
import com.daquv.quviagent.llm.common.SseEvent;
import com.daquv.quviagent.llm.common.SseEventParser;
import com.daquv.quviagent.llm.util.LlmAsync;
import static com.daquv.quviagent.llm.common.LlmBodyLog.bodyLength;

@Slf4j
public class OpenRouterClient extends AbstractLlmProvider {

    private final LlmHttpClient httpClient;
    private final OpenRouterRequestBuilder requestBuilder;
    private final OpenRouterResponseParser responseParser;

    /** 모델 목록(메타데이터) endpoint — 운영자 URL 과 무관하게 OpenRouter 의 고정 주소다. */
    static final String MODELS_URL = "https://openrouter.ai/api/v1/models";

    public OpenRouterClient(LlmConfig llmConfig, LlmHttpTransport transport) {
        super(llmConfig);
        this.httpClient = new LlmHttpClient(transport)
                .withEndpoints(llmConfig.getUrlSpec(), List.of(OpenAiUrlNormalizer::chatCompletions));
        this.requestBuilder = new OpenRouterRequestBuilder(objectMapper);
        this.responseParser = new OpenRouterResponseParser(objectMapper);
    }

    /**
     * OpenRouter {@code /api/v1/models} — 모델 id 와 {@code context_length} 를 한 번에 준다.
     * 연결 테스트와 context window 조회가 이 하나를 공유한다(타임아웃만 호출 측이 정한다).
     */
    @Override
    public List<ModelInfo> fetchModels(Duration timeout) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Accept", "application/json");
        if (llmConfig.getApiKey() != null && !llmConfig.getApiKey().isEmpty()) {
            headers.put("Authorization", "Bearer " + llmConfig.getApiKey());
        }
        CustomHeaders.apply(headers, llmConfig);
        return ModelListParser.openAiStyle(objectMapper, httpClient.get(MODELS_URL, headers, timeout));
    }

    // 운영자는 OpenRouter 가 안내하는 …/api/v1 을 넣기도, 풀 경로를 넣기도 한다 — 그대로 보내면 앞쪽이 404 다.
    String requestUrl() {
        return OpenAiUrlNormalizer.chatCompletions(llmConfig.getUrl());
    }

    // 키가 없으면 빈 Bearer 를 싣지 않는다(fetchModels 와 같다). custom header 보다 먼저 넣어 그쪽이 덮을 수 있게 둔다.
    Map<String, String> buildHeaders(boolean streaming) {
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

    @Override
    public boolean supportsContextWindowFetch() {
        return true;
    }

    @Override
    public boolean supportsModelListing() {
        return true;
    }

    @Override
    public CompletableFuture<LlmResponse> callModelStructured(LlmRequest request,
            String generationId, String workflowId) {
        log.info("OpenRouter API call started (structured) - model: {}", llmConfig.getModelName());

        return withProfiling("OpenRouter", workflowId, callOpenRouterApi(request))
                .exceptionally(throwable -> {
                    throw LlmFailures.translate("OpenRouter API call failed", "OpenRouter API call failed: ", throwable);
                });
    }

    private CompletableFuture<LlmResponse> callOpenRouterApi(LlmRequest request) {
        return LlmAsync.supplyAsync(() -> {
            try {
                logRequestSummary("OpenRouter", request);

                Map<String, Object> requestBody = BodyOverrides.apply(requestBuilder.buildStructuredRequest(llmConfig, request), llmConfig);

                String requestBodyStr = objectMapper.writeValueAsString(requestBody);
                String requestUrl = requestUrl();

                log.debug("OpenRouter request length: {}", bodyLength(requestBodyStr));

                Map<String, String> headers = CustomHeaders.applyCacheKey(buildHeaders(false), llmConfig,
                        request.getCacheKey());

                String responseBody = httpClient.post(requestUrl, requestBodyStr, headers);

                log.info("OpenRouter HTTP response status: 2xx");
                log.debug("OpenRouter HTTP response length: {}", bodyLength(responseBody));

                VllmResponseDto responseDto = objectMapper.readValue(responseBody, VllmResponseDto.class);
                LlmResponse llmResponse = responseParser.parseStructured(responseDto, responseBody);

                logResponseSummary("OpenRouter", llmResponse);

                return llmResponse;

            } catch (Exception e) {
                throw LlmFailures.translateCall("OpenRouter call failed", e);
            }
        });
    }

    @Override
    public CompletableFuture<LlmResponse> callModelStructuredStream(LlmRequest request,
            Consumer<StreamChunk> onChunk, String generationId, String workflowId) {
        log.info("OpenRouter API stream call started - model: {}", llmConfig.getModelName());

        return withProfiling("OpenRouter", workflowId, callOpenRouterApiStream(request, onChunk))
                .exceptionally(throwable -> {
                    throw LlmFailures.translate("OpenRouter API stream call failed", "OpenRouter API stream call failed: ", throwable);
                });
    }

    private CompletableFuture<LlmResponse> callOpenRouterApiStream(LlmRequest request, Consumer<StreamChunk> onChunk) {
        return LlmAsync.supplyAsync(() -> {
            try {
                logRequestSummary("OpenRouter", request);

                Map<String, Object> requestBody = BodyOverrides.apply(
                        requestBuilder.buildStructuredRequest(llmConfig, request, true), llmConfig);
                String requestBodyStr = objectMapper.writeValueAsString(requestBody);
                String requestUrl = requestUrl();

                log.debug("OpenRouter stream request length: {}", bodyLength(requestBodyStr));

                Map<String, String> headers = CustomHeaders.applyCacheKey(buildHeaders(true), llmConfig,
                        request.getCacheKey());

                OpenAiStreamAccumulator acc = new OpenAiStreamAccumulator(objectMapper, "openrouter", onChunk);
                boolean[] doneSeen = {false};
                SseEventParser parser = new SseEventParser((SseEvent event) -> {
                    if (event.isDone()) {
                        doneSeen[0] = true;
                        return;
                    }
                    if (event.getData() != null && !event.getData().isEmpty()) {
                        acc.feed(event.getData());
                    }
                });

                httpClient.postStream(requestUrl, requestBodyStr, headers, parser::feedLine);
                parser.finish();

                LlmResponse llmResponse = acc.finish(doneSeen[0]);
                logResponseSummary("OpenRouter", llmResponse);
                return llmResponse;

            } catch (Exception e) {
                throw LlmFailures.translateCall("OpenRouter stream call failed", e);
            }
        });
    }
}
