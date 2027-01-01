package com.daquv.quviagent.llm.gemini;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import lombok.extern.slf4j.Slf4j;

import com.daquv.quviagent.llm.common.CustomHeaders;
import com.daquv.quviagent.llm.common.DecisionAsk;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.GeminiResponseDto;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.StreamChunk;
import com.daquv.quviagent.llm.common.LlmException;
import com.daquv.quviagent.llm.common.LlmHttpClient;
import com.daquv.quviagent.llm.common.SseEvent;
import com.daquv.quviagent.llm.common.SseEventParser;
import com.daquv.quviagent.llm.util.LlmAsync;
import com.fasterxml.jackson.databind.ObjectMapper;
import static com.daquv.quviagent.llm.common.LlmBodyLog.bodyLength;

@Slf4j
class GeminiHttpDelegate {

    static final String API_KEY_HEADER = "x-goog-api-key";

    private final LlmConfig llmConfig;
    private final ObjectMapper objectMapper;
    private final LlmHttpClient httpClient;
    private final GeminiRequestBuilder requestBuilder;
    private final GeminiResponseParser responseParser;
    private final GeminiDecisionRequestBuilder decisionRequestBuilder = new GeminiDecisionRequestBuilder();
    private final GeminiDecisionResponseParser decisionResponseParser = new GeminiDecisionResponseParser();

    GeminiHttpDelegate(LlmConfig llmConfig, ObjectMapper objectMapper, LlmHttpClient httpClient,
                       GeminiRequestBuilder requestBuilder, GeminiResponseParser responseParser) {
        this.llmConfig = llmConfig;
        this.objectMapper = objectMapper;
        this.httpClient = httpClient;
        this.requestBuilder = requestBuilder;
        this.responseParser = responseParser;
    }

    CompletableFuture<LlmResponse> callStructured(LlmRequest request) {
        return LlmAsync.supplyAsync(() -> {
            try {
                Map<String, Object> requestBody = requestBuilder.buildStructuredRequest(llmConfig, request);
                String requestBodyStr = objectMapper.writeValueAsString(requestBody);

                Map<String, String> headers = CustomHeaders.applyCacheKey(jsonHeaders(false), llmConfig,
                        request.getCacheKey());

                String responseBody = httpClient.post(
                        GeminiUrls.generate(llmConfig.getUrl(), llmConfig.getModelName()), requestBodyStr, headers);

                log.info("Gemini HTTP response status (structured): 2xx");
                log.debug("Gemini HTTP response length (structured): {}", bodyLength(responseBody));

                if (GeminiTranscription.applies(llmConfig, request)) {
                    return responseParser.parseTranscription(responseBody);
                }
                GeminiResponseDto responseDto = objectMapper.readValue(responseBody, GeminiResponseDto.class);
                return responseParser.parseStructuredHttp(responseDto, responseBody);

            } catch (LlmException e) {
                throw e;
            } catch (Exception e) {
                throw new RuntimeException("Gemini API 호출 실패: " + e.getMessage(), e);
            }
        });
    }

    CompletableFuture<LlmResponse> callStructuredStream(LlmRequest request, Consumer<StreamChunk> onChunk) {
        return LlmAsync.supplyAsync(() -> {
            try {
                Map<String, Object> requestBody = requestBuilder.buildStructuredRequest(llmConfig, request);
                String requestBodyStr = objectMapper.writeValueAsString(requestBody);

                String urlString = GeminiUrls.stream(llmConfig.getUrl(), llmConfig.getModelName());

                Map<String, String> headers = CustomHeaders.applyCacheKey(jsonHeaders(true), llmConfig,
                        request.getCacheKey());

                GeminiStreamAccumulator acc = new GeminiStreamAccumulator(objectMapper, onChunk,
                        GeminiStreamAccumulator.RawContentFormat.HTTP_MAP);
                SseEventParser parser = new SseEventParser((SseEvent event) -> {
                    if (event.getData() != null && !event.getData().isEmpty()) {
                        acc.feedHttpFrame(event.getData());
                    }
                });

                httpClient.postStream(urlString, requestBodyStr, headers, parser::feedLine);
                parser.finish();

                LlmResponse llmResponse = acc.finish();
                log.info("Gemini stream response: content={} chars, toolCalls={}",
                        bodyLength(llmResponse.getContent()),
                        llmResponse.hasToolCalls() ? llmResponse.getToolCalls().size() : 0);
                return llmResponse;

            } catch (LlmException e) {
                throw e;
            } catch (Exception e) {
                throw new RuntimeException("Gemini stream 호출 실패: " + e.getMessage(), e);
            }
        });
    }

    /**
     * {@code :countTokens} — {@code generateContentRequest} 로 감싸야 system instruction·tools 까지 센다
     * ({@code contents} 만 보내면 그 둘이 빠진다). 감싼 요청은 {@code model} 이 필수다.
     */
    int countTokens(LlmRequest request) throws Exception {
        Map<String, Object> inner = new LinkedHashMap<>();
        inner.put("model", GeminiUrls.modelPath(llmConfig.getModelName()));
        // 입력 쪽 key 를 이름으로 골라 담으면 builder 의 표기(system_instruction)와 어긋날 때 조용히 빠진다 —
        // 출력 설정만 빼고 생성 요청 그대로 싣는다.
        inner.putAll(requestBuilder.buildStructuredRequest(llmConfig, request));
        inner.remove("generationConfig");
        String url = GeminiUrls.countTokens(llmConfig.getUrl(), llmConfig.getModelName());
        String response = httpClient.post(url, objectMapper.writeValueAsString(Map.of("generateContentRequest", inner)),
                jsonHeaders(false), LlmHttpClient.METADATA_TIMEOUT);
        int count = objectMapper.readTree(response).path("totalTokens").asInt(-1);
        if (count < 0) {
            throw new IllegalStateException("countTokens 응답에 totalTokens 가 없음");
        }
        return count;
    }

    /** Decisions API — 질문마다 선택지 확률. 실패는 던진다. */
    Map<String, Map<String, Double>> decide(DecisionAsk ask, Duration timeout) throws Exception {
        String body = objectMapper.writeValueAsString(decisionRequestBuilder.build(ask));
        String response = httpClient.post(GeminiUrls.decisions(llmConfig.getUrl()), body, jsonHeaders(false), timeout);
        return decisionResponseParser.parse(objectMapper.readTree(response));
    }

    // key 는 header 로만 — URL 에 실으면 로그·proxy access log·예외 문구에 URL 과 함께 남는다.
    // custom header 보다 먼저 넣어 그쪽이 덮을 수 있게 둔다.
    private Map<String, String> jsonHeaders(boolean streaming) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type", "application/json");
        if (streaming) {
            headers.put("Accept", "text/event-stream");
        }
        if (llmConfig.getAuthType() == LlmConfig.AuthType.API_KEY) {
            if (llmConfig.getApiKey() == null || llmConfig.getApiKey().isEmpty()) {
                throw new RuntimeException("Gemini API Key is not set");
            }
            headers.put(API_KEY_HEADER, llmConfig.getApiKey());
        }
        return CustomHeaders.apply(headers, llmConfig);
    }
}
