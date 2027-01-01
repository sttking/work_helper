package com.daquv.quviagent.llm.common;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import lombok.extern.slf4j.Slf4j;

import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.StreamChunk;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.ObjectMapper;

import static com.daquv.quviagent.llm.common.LlmBodyLog.bodyLength;

@Slf4j
public abstract class AbstractLlmProvider {

    protected final LlmConfig llmConfig;
    protected final ObjectMapper objectMapper;

    protected AbstractLlmProvider(LlmConfig llmConfig) {
        this.llmConfig = llmConfig;
        this.objectMapper = JsonMappers.DEFAULT;
    }

    public abstract CompletableFuture<LlmResponse> callModelStructured(LlmRequest request,
            String generationId, String workflowId);

    /** {@code onChunk} 는 null 이 아니다 — 호출 측이 no-op 으로 바꿔 넘긴다. */
    public abstract CompletableFuture<LlmResponse> callModelStructuredStream(LlmRequest request,
            Consumer<StreamChunk> onChunk, String generationId, String workflowId);

    /**
     * provider 의 모델 목록 endpoint({@code GET …/models})를 호출해 목록을 반환한다 —
     * <b>provider 가 구현하는 유일한 조회 원시연산</b>.
     *
     * <p>두 소비자가 이 하나를 공유한다: 설정 화면 연결 테스트({@link #listModels()})와
     * context window 해석({@link #fetchContextWindow()}). ⛔ 소비자별로 GET 을 따로 두지 말 것 —
     * provider 마다 URL 조립·헤더·인증이 두 벌이 된다.
     *
     * <p>구현 계약: <b>실패를 삼키지 말 것</b>(401/404/타임아웃 그대로 throw). 삼킬지 말지는
     * 호출 측이 정한다 — 진단 경로는 원인을 보여줘야 하고, 배경 조회는 조용히 fallback 한다.
     * 응답이 목록 형태가 아니면 빈 목록({@link ModelListParser}).
     *
     * @param timeout GET 타임아웃 — 진단은 {@link LlmHttpClient#DIAGNOSTIC_TIMEOUT},
     *                배경 조회는 {@link LlmHttpClient#METADATA_TIMEOUT}
     * @throws UnsupportedOperationException {@link #supportsModelListing()} 이 false 인 provider
     */
    public List<ModelInfo> fetchModels(Duration timeout) {
        throw new UnsupportedOperationException(
                "모델 목록 조회를 지원하지 않는 provider: " + llmConfig.getModelType());
    }

    /**
     * provider API 에서 모델 context window(입력 토큰 한도)를 조회한다.
     *
     * <p>기본 구현은 {@link #fetchModels(Duration)} 결과에서 설정 모델 항목의 한도를 꺼낸다 —
     * 목록 응답이 이미 한도를 싣고 오는 provider(vllm·openrouter·gemini)는 이걸로 끝난다.
     * 목록이 한도를 주지 않는 provider(claude)만 단건 조회로 override 한다.
     *
     * <p>구현 계약: 네트워크/파싱 실패 시 throw 하지 말고 empty + debug 로그 — 질의 turn 중에
     * 타는 배경 경로라 실패가 사용자에게 보이면 안 된다(호출 측이 char 임계로 fallback).
     */
    public Optional<Integer> fetchContextWindow() {
        if (!supportsContextWindowFetch()) {
            return Optional.empty();
        }
        try {
            List<ModelInfo> models = fetchModels(LlmHttpClient.METADATA_TIMEOUT);
            ModelRoots.record(llmConfig, ModelInfo.resolveRoot(models, llmConfig.getModelName()));
            ModelOwners.record(llmConfig, ModelInfo.resolveOwner(models, llmConfig.getModelName()));
            ModelOutputLimits.record(llmConfig, ModelInfo.resolveOutputLimit(models, llmConfig.getModelName()));
            return ModelInfo.resolveContextWindow(models, llmConfig.getModelName());
        } catch (Exception e) {
            log.debug("context window 자동 조회 실패 (무시) — modelType: {}, error: {}",
                    llmConfig.getModelType(), e.toString());
            return Optional.empty();
        }
    }

    /**
     * 이 provider(현재 설정 기준)가 {@link #fetchContextWindow()} 동적 조회를 지원하는지.
     *
     * <p>기본 {@code false} — 목록에서 한도를 얻을 수 있거나 단건 조회를 구현한 provider 만
     * {@code true} 로 override 한다 (조회 가능 여부가 설정에 따라 갈리면 같은 조건으로 분기 —
     * 예: Gemini 는 API_KEY/SERVICE_ACCOUNT 모드만). UI 가 "auto 동작/수동 입력 필요" 안내를
     * 가르는 데 쓰고, 기본 {@link #fetchContextWindow()} 가 이 값을 게이트로 읽는다.
     *
     * <p>{@link #supportsModelListing()} 과는 <b>다르다</b> — gpt 는 목록은 되지만
     * ({@code supportsModelListing() == true}) 그 응답에 토큰 한도가 없어 여기선 false 다.
     */
    public boolean supportsContextWindowFetch() {
        return false;
    }

    /**
     * 설정 화면 LLM 연결 테스트용 목록 조회 — 사용자가 기다리는 진단 경로라
     * {@link LlmHttpClient#DIAGNOSTIC_TIMEOUT} 을 쓰고 <b>실패를 그대로 던진다</b>
     * (원인을 화면에 보여줘야 한다). 토큰을 쓰지 않고 URL·인증을 검증하며, 목록에 설정 모델명이
     * 있으면 호출 측이 거기서 판정을 끝낸다 — 없다고 실패로 삼지는 않는다(실제 호출로 fallback).
     */
    public final List<ModelInfo> listModels() {
        return fetchModels(LlmHttpClient.DIAGNOSTIC_TIMEOUT);
    }

    /**
     * 이 provider(현재 설정 기준)가 {@link #listModels()} 를 지원하는지.
     *
     * <p>기본 {@code false} — 목록 endpoint 가 아예 없는 managed 계열(vertex)이 여기 남는다.
     * 호출 측(연결 테스트)은 false 면 실제 호출 1회(ping)로 fallback 한다. {@code listModels()} 를
     * 구현한 provider 만 true 로 override 하며, 인증 모드에 따라 갈리면 같은 조건으로 분기할 것
     * (예: Claude 는 x-api-key 가 있어야 Models API 호출 가능).
     */
    public boolean supportsModelListing() {
        return false;
    }

    /**
     * 이 요청의 입력 토큰을 provider 의 토큰 세기 API 로 정확히 센다 — 창 경계에 걸린 요청에만 불린다.
     *
     * <p>구현 계약: 실패는 throw ({@link ModelTokenCalibration} 이 그 모델을 근사로 돌린다). 타임아웃은
     * {@link LlmHttpClient#METADATA_TIMEOUT} — 본 호출 앞에 끼므로 길면 그만큼 답이 늦는다.
     *
     * @throws UnsupportedOperationException {@link #supportsTokenCount()} 가 false 인 provider
     */
    public int countInputTokens(LlmRequest request) {
        throw new UnsupportedOperationException(
                "토큰 세기를 지원하지 않는 provider: " + llmConfig.getModelType());
    }

    /** 기본 {@code false} — 세기 API 가 없는 provider(gpt·openrouter·vertex)가 여기 남는다. */
    public boolean supportsTokenCount() {
        return false;
    }

    /**
     * provider 의 판정 API 로 판정 하나를 받는다 — 생성 없이 질문마다 선택지 확률. 실패는 던진다. 답하지 않은 질문은 답에서 빠진다.
     *
     * @throws UnsupportedOperationException {@link #supportsDecisions()} 가 false 인 provider
     */
    public DecisionAnswers decide(DecisionAsk ask, Duration timeout) {
        throw new UnsupportedOperationException("판정 API 를 지원하지 않는 provider: " + llmConfig.getModelType());
    }

    /** 기본 {@code false} — 판정 API 가 없는 provider. vllm 의 Decision Head 는 이 길이 아니다({@code LlmClient#decide}). */
    public boolean supportsDecisions() {
        return false;
    }

    /** 판정 API 가 한 요청에 받는 질문의 상한 — provider 가 정한 값이고, 넘으면 provider 가 요청을 거절한다. 판정 API 가 없으면 0. */
    public int maxDecisionQuestions() {
        return 0;
    }

    protected <T> CompletableFuture<T> withProfiling(String providerName, String workflowId,
            CompletableFuture<T> future) {
        long startTime = System.currentTimeMillis();
        return future
                .thenApply(result -> {
                    double elapsedTime = (System.currentTimeMillis() - startTime) / 1000.0;
                    if (workflowId != null) {
                        log.info("{} API profiling completed - workflowId: {}, elapsedTime: {}s",
                                providerName, workflowId, elapsedTime);
                    }
                    return result;
                });
    }

    protected void logRequestSummary(String providerLabel, LlmRequest request) {
        StringBuilder sb = new StringBuilder(providerLabel).append(" Request Details:");

        sb.append("\n  Model: ").append(llmConfig.getModelName())
          .append(", Temperature: ").append(llmConfig.getTemperature())
          .append(", MaxTokens: ").append(llmConfig.getMaxTokens());

        int userCount = 0, assistantCount = 0, toolCount = 0;
        int totalContentLength = 0;
        for (LlmMessage msg : request.getMessages()) {
            switch (msg.getRole()) {
                case "user": userCount++; break;
                case "assistant": assistantCount++; break;
                case "tool": toolCount++; break;
            }
            if (msg.getContent() != null) {
                totalContentLength += msg.getContent().length();
            }
        }
        sb.append("\n  Messages: ").append(request.getMessages().size())
          .append(" (user=").append(userCount)
          .append(", assistant=").append(assistantCount)
          .append(", tool=").append(toolCount)
          .append("), total content: ").append(totalContentLength).append(" chars");

        if (request.hasTools()) {
            sb.append("\n  Tools: [");
            for (int i = 0; i < request.getTools().size(); i++) {
                if (i > 0) sb.append(", ");
                sb.append(request.getTools().get(i).getName());
            }
            sb.append("]");
            if (request.getToolChoice() != null) {
                sb.append(", toolChoice=").append(request.getToolChoice());
            }
        }

        log.info(sb.toString());
    }

    protected void logResponseSummary(String providerLabel, LlmResponse response) {
        if (response.hasToolCalls()) {
            StringBuilder sb = new StringBuilder(providerLabel).append(" Response: tool_calls=[");
            for (int i = 0; i < response.getToolCalls().size(); i++) {
                if (i > 0) sb.append(", ");
                sb.append(response.getToolCalls().get(i).getName());
            }
            sb.append("]");
            if (response.getContent() != null && !response.getContent().isBlank()) {
                sb.append(", content: ").append(response.getContent().length()).append(" chars");
            }
            log.info(sb.toString());
        } else {
            log.info("{} Response: text, {} chars", providerLabel, bodyLength(response.getContent()));
        }
    }
}
