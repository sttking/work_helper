package com.daquv.quviagent.llm.claude;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import lombok.extern.slf4j.Slf4j;

import com.daquv.quviagent.llm.common.CustomHeaders;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.ClaudeResponseDto;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.StreamChunk;
import com.daquv.quviagent.llm.common.AbstractLlmProvider;
import com.daquv.quviagent.llm.common.LlmFailures;
import com.daquv.quviagent.llm.common.LlmHttpClient;
import com.daquv.quviagent.llm.common.LlmResponseParseException;
import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llm.common.ModelInfo;
import com.daquv.quviagent.llm.common.ModelListParser;
import com.daquv.quviagent.llm.common.SseEvent;
import com.daquv.quviagent.llm.common.SseEventParser;
import com.daquv.quviagent.llm.util.LlmAsync;
import static com.daquv.quviagent.llm.common.LlmBodyLog.bodyLength;

@Slf4j
public class ClaudeClient extends AbstractLlmProvider {

    private static final String ANTHROPIC_VERSION = "2023-06-01";

    private final LlmHttpClient httpClient;
    private final ClaudeRequestBuilder requestBuilder;
    private final ClaudeResponseParser responseParser;

    public ClaudeClient(LlmConfig llmConfig, LlmHttpTransport transport) {
        super(llmConfig);
        this.httpClient = new LlmHttpClient(transport, transport.signerFor(llmConfig))
                .withEndpoints(llmConfig.getUrlSpec());
        this.requestBuilder = new ClaudeRequestBuilder();
        this.responseParser = new ClaudeResponseParser();
    }

    @Override
    public CompletableFuture<LlmResponse> callModelStructured(LlmRequest request, String generationId, String workflowId) {
        log.info("Claude API call started (structured) - model: {}", llmConfig.getModelName());

        return withProfiling("Claude", workflowId, callClaudeApiStructured(request))
                .exceptionally(throwable -> {
                    throw LlmFailures.translate("Claude API call failed (structured)", "Claude API 호출 실패: ", throwable);
                });
    }

    private CompletableFuture<LlmResponse> callClaudeApiStructured(LlmRequest request) {
        return LlmAsync.supplyAsync(() -> {
            log.debug("Claude API structured call");

            Map<String, Object> requestBody = requestBuilder.buildStructuredRequest(llmConfig, request);

            try {
                String requestBodyStr = objectMapper.writeValueAsString(requestBody);

                Map<String, String> headers = CustomHeaders.applyCacheKey(buildHeaders(false), llmConfig,
                        request.getCacheKey());

                String responseBody = httpClient.post(llmConfig.getUrl(), requestBodyStr, headers);

                log.debug("Claude HTTP response status (structured): 2xx");
                log.debug("Claude HTTP response length (structured): {}", bodyLength(responseBody));

                ClaudeResponseDto responseDto;
                try {
                    responseDto = objectMapper.readValue(responseBody, ClaudeResponseDto.class);
                } catch (JsonProcessingException e) {
                    // 파서가 같은 응답을 거절할 때와 같은 종류로 — 호출하는 쪽은 종류로 복구를 가른다.
                    throw new LlmResponseParseException("Claude 응답 해석 실패: " + e.getMessage(), "Claude", e);
                }
                return responseParser.parseStructured(responseDto, responseBody);

            } catch (Exception e) {
                throw LlmFailures.translateCall("Claude API call failed", e);
            }
        });
    }

    @Override
    public CompletableFuture<LlmResponse> callModelStructuredStream(LlmRequest request,
            Consumer<StreamChunk> onChunk, String generationId, String workflowId) {
        log.info("Claude API stream call started - model: {}", llmConfig.getModelName());

        return withProfiling("Claude", workflowId, callClaudeApiStructuredStream(request, onChunk))
                .exceptionally(throwable -> {
                    throw LlmFailures.translate("Claude API stream call failed", "Claude API 호출 실패: ", throwable);
                });
    }

    private CompletableFuture<LlmResponse> callClaudeApiStructuredStream(LlmRequest request, Consumer<StreamChunk> onChunk) {
        return LlmAsync.supplyAsync(() -> {
            log.debug("Claude API structured stream call");

            Map<String, Object> requestBody = requestBuilder.buildStructuredRequest(llmConfig, request, true);

            try {
                String requestBodyStr = objectMapper.writeValueAsString(requestBody);

                Map<String, String> headers = CustomHeaders.applyCacheKey(buildHeaders(true), llmConfig,
                        request.getCacheKey());

                ClaudeStreamAccumulator acc = new ClaudeStreamAccumulator(objectMapper, onChunk);
                SseEventParser parser = new SseEventParser((SseEvent event) -> {
                    if (event.getData() != null && !event.getData().isEmpty()) {
                        acc.feed(event.getEvent(), event.getData());
                    }
                });

                httpClient.postStream(llmConfig.getUrl(), requestBodyStr, headers, parser::feedLine);
                parser.finish();

                LlmResponse llmResponse = acc.finish();
                log.info("Claude stream response: content={} chars, toolCalls={}",
                        bodyLength(llmResponse.getContent()),
                        llmResponse.hasToolCalls() ? llmResponse.getToolCalls().size() : 0);
                return llmResponse;

            } catch (Exception e) {
                throw LlmFailures.translateCall("Claude API stream call failed", e);
            }
        });
    }

    /**
     * Anthropic Models API({@code GET /v1/models/{model_id}})의 {@code max_input_tokens}
     * (모델 context window)를 조회한다.
     *
     * <p>Anthropic 은 Models API 의 {@code ModelInfo} 에 {@code max_input_tokens}
     * ("Maximum input context window size in tokens") 를 노출한다 — gpt 와 달리 조회 가능.
     * config.url 은 {@code .../v1/messages} 전체 URL 이라 {@code /v1} base 를 도출해
     * {@code {base}/models/{modelName}} 을 만든다. x-api-key 미설정(무인증) 시 미지원.
     * 네트워크/파싱 실패는 throw 하지 않고 empty (호출 측 fallback).
     */
    @Override
    public Optional<Integer> fetchContextWindow() {
        if (llmConfig.getApiKey() == null || llmConfig.getApiKey().isEmpty()) {
            return Optional.empty();
        }
        String modelInfoUrl = deriveModelInfoUrl(llmConfig.getUrl(), llmConfig.getModelName());
        try {
            return parseMaxInputTokens(httpClient.get(modelInfoUrl, modelsApiHeaders()));
        } catch (Exception e) {
            log.debug("Claude context window 조회 실패 (무시) — url: {}, error: {}",
                    modelInfoUrl, e.toString());
            return Optional.empty();
        }
    }

    /**
     * Anthropic {@code POST /v1/messages/count_tokens}. 본문은 본 호출의 것에서 세기 API 가 받는 칸만
     * 옮긴다 — {@code max_tokens}·{@code temperature} 같은 생성 칸을 실으면 400 이다.
     */
    @Override
    public int countInputTokens(LlmRequest request) {
        try {
            Map<String, Object> full = requestBuilder.buildStructuredRequest(llmConfig, request);
            Map<String, Object> body = new LinkedHashMap<>();
            for (String k : List.of("model", "system", "messages", "tools", "tool_choice", "thinking")) {
                if (full.get(k) != null) {
                    body.put(k, full.get(k));
                }
            }
            String url = deriveModelsListUrl(llmConfig.getUrl()).replaceFirst("/models$", "/messages/count_tokens");
            String response = httpClient.post(url, objectMapper.writeValueAsString(body), buildHeaders(false),
                    LlmHttpClient.METADATA_TIMEOUT);
            int count = objectMapper.readTree(response).path("input_tokens").asInt(-1);
            if (count < 0) {
                throw new IllegalStateException("count_tokens 응답에 input_tokens 가 없음");
            }
            return count;
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Claude count_tokens 실패: " + e.getMessage(), e);
        }
    }

    /** 생각 수준을 읽는 모델인가 — effort 는 adaptive thinking 일 때만 실린다(LLM-I17). 그 밖의 세대는 effort 를 버린다. */
    public static boolean readsEffort(String modelName) {
        return ClaudeModels.adaptiveOnly(modelName);
    }

    /** {@link #supportsContextWindowFetch()} 와 같은 가드 — x-api-key 가 있어야 부를 수 있다. */
    @Override
    public boolean supportsTokenCount() {
        return llmConfig.getApiKey() != null && !llmConfig.getApiKey().isEmpty();
    }

    /** {@link #fetchContextWindow()} 의 가드와 동일 — x-api-key 가 있어야 Models API 호출 가능. */
    @Override
    public boolean supportsContextWindowFetch() {
        return llmConfig.getApiKey() != null && !llmConfig.getApiKey().isEmpty();
    }

    /**
     * Anthropic Models API({@code GET /v1/models}) 의 모델 id 목록 — 연결 테스트용.
     * 기본 페이지 크기가 작아(20) 설정 모델이 다음 페이지로 밀리면 "없는 모델" 오진이 되므로
     * 최대치({@code limit=1000})로 한 번에 받는다.
     *
     * <p>다른 provider 와 달리 <b>이 목록은 토큰 한도를 싣지 않는다</b>({@code contextWindow == null}) —
     * 한도는 단건 조회({@code GET /v1/models/{id}} 의 {@code max_input_tokens})에만 있어
     * {@link #fetchContextWindow()} 를 목록 위에 얹지 않고 따로 둔다.
     */
    @Override
    public List<ModelInfo> fetchModels(Duration timeout) {
        String url = deriveModelsListUrl(llmConfig.getUrl()) + "?limit=1000";
        return ModelListParser.openAiStyle(objectMapper, httpClient.get(url, modelsApiHeaders(), timeout));
    }

    /** {@link #supportsContextWindowFetch()} 와 동일 — x-api-key 가 있어야 Models API 호출 가능. */
    @Override
    public boolean supportsModelListing() {
        return llmConfig.getApiKey() != null && !llmConfig.getApiKey().isEmpty();
    }

    /**
     * config.url(보통 {@code .../v1/messages} 전체 URL)에서 {@code /v1} base 를 도출해
     * {@code {base}/models}(목록)를 만든다. 단건 조회({@link #deriveModelInfoUrl})와 같은 base 규칙.
     */
    static String deriveModelsListUrl(String configUrl) {
        String base = "https://api.anthropic.com/v1";
        if (configUrl != null) {
            int idx = configUrl.indexOf("/v1");
            if (idx > 0) {
                base = configUrl.substring(0, idx + "/v1".length());
            }
        }
        return base + "/models";
    }

    /**
     * config.url(보통 {@code .../v1/messages} 전체 URL)에서 {@code /v1} base 를 도출해
     * {@code {base}/models/{modelName}} 을 만든다. 도출 불가 시 api.anthropic.com 기본 host.
     */
    static String deriveModelInfoUrl(String configUrl, String modelName) {
        return deriveModelsListUrl(configUrl) + "/" + modelName;
    }

    /** {@code GET /v1/models/{model_id}} 응답의 {@code max_input_tokens} 추출. 부재/0/파싱 실패 시 empty. */
    Optional<Integer> parseMaxInputTokens(String responseBody) {
        try {
            int maxInputTokens = objectMapper.readTree(responseBody)
                    .path("max_input_tokens").asInt(0);
            return maxInputTokens > 0 ? Optional.of(maxInputTokens) : Optional.empty();
        } catch (Exception e) {
            log.debug("Claude models.get 응답 파싱 실패 (무시): {}", e.toString());
            return Optional.empty();
        }
    }

    // custom header 보다 먼저 넣어 그쪽이 덮을 수 있게 둔다.
    private Map<String, String> buildHeaders(boolean streaming) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type", "application/json");
        if (streaming) {
            headers.put("Accept", "text/event-stream");
        }
        return baseHeaders(headers);
    }

    private Map<String, String> modelsApiHeaders() {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Accept", "application/json");
        return baseHeaders(headers);
    }

    private Map<String, String> baseHeaders(Map<String, String> headers) {
        // 키 없이 서명으로 인증하는 endpoint(Bedrock SigV4)에 빈 x-api-key 를 보내지 않는다
        if (llmConfig.getApiKey() != null && !llmConfig.getApiKey().isEmpty()) {
            headers.put("x-api-key", llmConfig.getApiKey());
        }
        headers.put("anthropic-version", ANTHROPIC_VERSION);
        return CustomHeaders.apply(headers, llmConfig);
    }
}
