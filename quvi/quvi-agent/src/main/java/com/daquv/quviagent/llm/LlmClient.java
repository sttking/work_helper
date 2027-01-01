package com.daquv.quviagent.llm;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import lombok.extern.slf4j.Slf4j;

import com.daquv.quviagent.llm.common.AbstractLlmProvider;
import com.fasterxml.jackson.databind.JsonNode;
import com.daquv.quviagent.llm.common.CapturedState;
import com.daquv.quviagent.llm.common.ChoiceReadout;
import com.daquv.quviagent.llm.common.DecisionAnswers;
import com.daquv.quviagent.llm.common.DecisionAsk;
import com.daquv.quviagent.llm.common.DecisionReply;
import com.daquv.quviagent.llm.common.DecodingProcessorSupport;
import com.daquv.quviagent.llm.common.ImageInputSupport;
import com.daquv.quviagent.llm.common.LinkingReply;
import com.daquv.quviagent.llm.common.ModelInfo;
import com.daquv.quviagent.llm.common.ModelTokenCalibration;
import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.StreamChunk;
import com.daquv.quviagent.llm.claude.ClaudeClient;
import com.daquv.quviagent.llm.gemini.GeminiClient;
import com.daquv.quviagent.llm.gpt.GptClient;
import com.daquv.quviagent.llm.openrouter.OpenRouterClient;
import com.daquv.quviagent.llm.util.LlmAsync;
import com.daquv.quviagent.llm.vertex.VertexClient;
import com.daquv.quviagent.llm.vllm.VllmClient;

/**
 * LlmClient 핵심 클래스
 * LLM 연결을 추상화하여 다양한 LLM 모델을 통합적으로 사용할 수 있게 해주는 클래스
 */
@Slf4j
public class LlmClient {
    
    private final VllmClient vllmRequest;
    private final GeminiClient geminiRequest;
    private final GptClient gptRequest;
    private final ClaudeClient claudeRequest;
    private final OpenRouterClient openRouterRequest;
    private final VertexClient vertexRequest;
    private final LlmConfig llmConfig;
    private final LlmHttpTransport transport;

    // 큰 vision 모델은 첫 그림 처리에 수 초가 걸린다 — 짧게 잡으면 받는 모델도 '모름' 으로 남아 매번 다시 묻는다
    private static final long IMAGE_PROBE_TIMEOUT_SECONDS = 30;

    // 몇 토큰짜리지만 바쁜 서버에서는 줄을 선다 — 규칙을 실으려는 호출은 이보다 짧게만 기다리고, 확인은 뒤에서 마저 끝난다
    private static final Duration DECODING_PROCESSOR_PROBE_TIMEOUT = Duration.ofSeconds(30);

    /**
     * ⚠️ 생성 시점에 <b>전 provider 클라이언트를 모두</b> 만든다 — modelType 과 무관하게 6개가 생긴다.
     *
     * @param transport 공유 java.net.http 풀(Spring bean) — provider 들이 함께 쓴다. 여기에 요청별
     *                  클라이언트를 넘기면 연결 풀이 요청 수만큼 늘어난다.
     */
    public LlmClient(LlmConfig llmConfig, LlmHttpTransport transport) {
        this.llmConfig = llmConfig;
        this.transport = transport;
        this.vllmRequest = new VllmClient(llmConfig, transport);
        this.geminiRequest = new GeminiClient(llmConfig, transport);
        this.gptRequest = new GptClient(llmConfig, transport);
        this.claudeRequest = new ClaudeClient(llmConfig, transport);
        this.openRouterRequest = new OpenRouterClient(llmConfig, transport);
        this.vertexRequest = new VertexClient(llmConfig, transport);

        log.debug("LlmClient instance created successfully");
    }

    /** 이 인스턴스가 쓰는 공유 transport — node rebind(NodeLlmConfigFactory) 시 재사용. */
    public LlmHttpTransport getTransport() {
        return transport;
    }
    
    /** {@code vertex}(managed) 와 {@code vertex-endpoint}(self-deployed) 는 같은 VertexClient 로 라우팅. */
    private static boolean isVertex(String modelType) {
        return "vertex".equalsIgnoreCase(modelType) || "vertex-endpoint".equalsIgnoreCase(modelType);
    }

    /**
     * 현재 설정의 provider API 에서 모델 context window(입력 토큰 한도)를 조회한다.
     *
     * <p>대부분의 provider 는 모델 목록 응답이 한도를 함께 실어 보내 그걸로 해석하고
     * (vllm {@code max_model_len} / openrouter {@code context_length} / gemini
     * {@code inputTokenLimit}), 목록이 한도를 주지 않는 claude 만 단건 조회
     * ({@code /v1/models/&#123;id&#125;} {@code max_input_tokens})를 쓴다. gpt 는 목록에 한도가 없어
     * 미지원(수동 입력)이고, vertex 는 목록 자체가 없다.
     *
     * <p>모든 실패는 {@link java.util.Optional#empty()} (throw 하지 않음). 블로킹 호출
     * (짧은 타임아웃) — 호출 측에서 캐싱을 전제로 한다.
     */
    public Optional<Integer> fetchContextWindow() {
        return providerFor(llmConfig.getModelType())
                .flatMap(AbstractLlmProvider::fetchContextWindow);
    }

    /** 출력 상한 계산이 provider 에게 묻는 창·토큰 수. */
    private final ModelTokenCalibration.Probe tokenProbe = new ModelTokenCalibration.Probe() {
        @Override
        public boolean supportsWindowFetch() {
            return supportsContextWindowFetch();
        }

        @Override
        public Optional<Integer> fetchWindow() {
            return fetchContextWindow();
        }

        @Override
        public boolean supportsTokenCount() {
            return providerFor(llmConfig.getModelType())
                    .map(AbstractLlmProvider::supportsTokenCount).orElse(false);
        }

        @Override
        public int countInputTokens(LlmRequest request) {
            return providerFor(llmConfig.getModelType())
                    .orElseThrow(LlmClient.this::unsupportedModelType)
                    .countInputTokens(request);
        }
    };

    /**
     * 현재 설정의 provider 가 {@link #fetchContextWindow()} 동적 조회를 지원하는지.
     * UI 가 "auto 동작 / 수동 입력 필요" 안내를 가르는 데 쓴다
     * (provider 목록 하드코딩 금지, 이 LLM 모듈 구현이 단일 소스).
     */
    public boolean supportsContextWindowFetch() {
        return providerFor(llmConfig.getModelType())
                .map(AbstractLlmProvider::supportsContextWindowFetch).orElse(false);
    }

    /**
     * 현재 설정의 provider 모델 목록({@code GET …/models})을 조회한다 — 설정 화면 연결 테스트용
     * 범용 probe. 토큰을 소비하지 않으면서 URL·인증을 검증하고, 목록에 설정 모델명이 있으면
     * 모델명까지 한 번에 확인된다(없으면 실제 호출 1회로 가린다 — 실패로 삼지 않는다).
     *
     * <p>{@link #fetchContextWindow()} 와 같은 조회를 공유하지만 <b>실패를 삼키지 않는다</b> —
     * 401/404/타임아웃은 그대로 던져 호출 측이 사용자에게 원인을 보여준다. 목록 endpoint 가 없는
     * vertex 계열은 {@link #supportsModelListing()} 이 false 이며 호출 시
     * {@link UnsupportedOperationException}.
     *
     * @return 모델 목록 (목록 형태가 아닌 응답이면 빈 목록). 한도를 주지 않는 provider 는
     *         {@link ModelInfo#contextWindow()} 가 null
     */
    public List<ModelInfo> listModels() {
        return providerFor(llmConfig.getModelType())
                .orElseThrow(this::unsupportedModelType)
                .listModels();
    }

    /**
     * 현재 설정의 provider 가 {@link #listModels()} 를 지원하는지 — 연결 테스트가
     * "목록 probe / 실제 호출 1회 fallback" 를 가르는 데 쓴다.
     *
     * <p>{@link #supportsContextWindowFetch()} 와 <b>같지 않다</b>: gpt 는 목록은 되지만
     * 그 응답에 토큰 한도가 없다.
     */
    public boolean supportsModelListing() {
        return providerFor(llmConfig.getModelType())
                .map(AbstractLlmProvider::supportsModelListing).orElse(false);
    }

    /** modelType → provider. 미지원 타입은 {@code Optional.empty()}. */
    private Optional<AbstractLlmProvider> providerFor(String modelType) {
        return Optional.ofNullable(resolveProvider(modelType));
    }

    private AbstractLlmProvider resolveProvider(String modelType) {
        if ("vllm".equalsIgnoreCase(modelType)) {
            return vllmRequest;
        } else if ("gemini".equalsIgnoreCase(modelType)) {
            return geminiRequest;
        } else if ("gpt".equalsIgnoreCase(modelType)) {
            return gptRequest;
        } else if ("claude".equalsIgnoreCase(modelType)) {
            return claudeRequest;
        } else if ("openrouter".equalsIgnoreCase(modelType)) {
            return openRouterRequest;
        } else if (isVertex(modelType)) {
            return vertexRequest;
        }
        return null;
    }

    private IllegalArgumentException unsupportedModelType() {
        return new IllegalArgumentException("Unsupported model type: " + llmConfig.getModelType()
                + ". Supported types: vllm, gemini, gpt, claude, openrouter, vertex, vertex-endpoint");
    }

    /**
     * LlmRequest를 사용한 통합 LLM 호출.
     * system prompt, messages, tools를 포함할 수 있으며, 구조화된 응답(LlmResponse)을 반환합니다.
     * tools가 없으면 텍스트 전용 호출로 동작합니다.
     *
     * @param request      LLM 요청 (system prompt, messages, tools 포함 가능)
     */
    public CompletableFuture<LlmResponse> callLLM(String nodeName, LlmRequest request, String generationId, String workflowId) {
        String normalizedNodeName = nodeName == null ? "" : nodeName.trim().toLowerCase(Locale.ROOT);
        if (normalizedNodeName.isEmpty()) {
            log.warn("Node name is empty, calling default model");
        }

        // endpoint 는 호출마다 같고 on-prem 에선 container 내부 주소라 INFO 에 싣지 않는다
        log.info("callLLM routing - node: {}, model: {}, tools: {}",
                nodeName, llmConfig.getModelName(), request.hasTools() ? "yes" : "no");
        log.debug("callLLM endpoint - url: {}", llmConfig.getUrl());
        return logUsage(nodeName, request, callModelStructured(request, generationId, workflowId));
    }

    /**
     * 토큰 스트리밍 LLM 호출.
     *
     * <p>{@code request.isStreaming()} 이 true 이면 provider 의 SSE 엔드포인트를 사용하여
     * {@code onChunk} 로 토큰 delta 를 push 하고, 최종 누적 응답을 {@link LlmResponse} 로 반환한다.</p>
     *
     * <p>설정({@code llmConfig.isStreamingDefault()})이 true 이고 {@code request.isStreaming()}
     * 이 기본값(false)이면, 이 메서드는 config fallback 을 적용해 streaming 으로 호출한다.
     * streaming 이 최종적으로 false 인 경우 기존 비스트림 경로로 위임하고 {@code onChunk} 는
     * 최종 텍스트 1회 + {@link StreamChunk#done()} 로 호출된다.</p>
     *
     * @param onChunk      토큰 청크 콜백 (nullable 이면 no-op)
     */
    public CompletableFuture<LlmResponse> callLLMStream(String nodeName, LlmRequest request,
            Consumer<StreamChunk> onChunk, String generationId, String workflowId) {
        if (request == null) {
            CompletableFuture<LlmResponse> failed = new CompletableFuture<>();
            failed.completeExceptionally(new IllegalArgumentException("LlmRequest must not be null"));
            return failed;
        }
        boolean streaming = request.isStreaming() || llmConfig.isStreamingDefault();
        if (streaming && !request.isStreaming()) {
            // config default 를 요청에 반영 (provider 가 request 를 참조하는 경우 대비)
            request.setStreaming(true);
        }

        log.info("callLLMStream routing - node: {}, model: {}, streaming: {}",
                nodeName, llmConfig.getModelName(), streaming);
        log.debug("callLLMStream endpoint - url: {}", llmConfig.getUrl());

        if (!streaming) {
            // 비스트림 fallback: 전체 결과를 받은 뒤 단일 청크로 emit
            Consumer<StreamChunk> safeOnChunk = onChunk != null ? onChunk : c -> {};
            return logUsage(nodeName, request, callModelStructured(request, generationId, workflowId))
                    .thenApply(response -> {
                        if (response.getContent() != null && !response.getContent().isEmpty()) {
                            safeOnChunk.accept(StreamChunk.text(response.getContent()));
                        }
                        safeOnChunk.accept(StreamChunk.done());
                        return response;
                    });
        }

        return logUsage(nodeName, request,
                callModelStructuredStream(request, onChunk != null ? onChunk : c -> {}, generationId, workflowId));
    }

    private CompletableFuture<LlmResponse> callModelStructuredStream(LlmRequest request,
            Consumer<StreamChunk> onChunk, String generationId, String workflowId) {
        capOutput(request);
        return providerFor(llmConfig.getModelType())
                .map(provider -> provider.callModelStructuredStream(request, onChunk, generationId, workflowId))
                .orElseGet(() -> CompletableFuture.failedFuture(unsupportedModelType()));
    }

    /**
     * 구조화된 LLM 요청을 전송합니다. (내부 라우팅)
     */
    private CompletableFuture<LlmResponse> callModelStructured(LlmRequest request, String generationId, String workflowId) {
        capOutput(request);
        return providerFor(llmConfig.getModelType())
                .map(provider -> provider.callModelStructured(request, generationId, workflowId))
                .orElseGet(() -> CompletableFuture.failedFuture(unsupportedModelType()));
    }

    /**
     * routing 로그와 짝이 되는 완료 로그. usage 를 안 내려보내는 provider/응답에서는 아무것도 찍지 않는다.
     * 같은 자리에서 이 모델의 글자/토큰 비율을 기록한다({@link ModelTokenCalibration}) — 요청 글자 수와 provider 가 센
     * 입력 토큰이 함께 있는 유일한 자리다.
     *
     * <p>캐시 히트분은 여기 말고는 볼 곳이 없다 — 화면(admin history)은 입력/출력만 보이고, raw 응답 바디는
     * DEBUG 레벨에서만 남는다.</p>
     */
    private CompletableFuture<LlmResponse> logUsage(String nodeName, LlmRequest request,
                                                    CompletableFuture<LlmResponse> future) {
        return future.thenApply(response -> {
            if (response != null && response.getUsage() != null) {
                log.info("callLLM usage - node: {}, model: {}, {}",
                        nodeName, llmConfig.getModelName(), response.getUsage().toLogString());
                ModelTokenCalibration.shared().observe(llmConfig, request, response.getUsage().getInputTokens());
            }
            return response;
        });
    }

    /**
     * 설정 출력 상한이 창 − 이번 입력보다 크면 이번 요청만 줄인다. 모델을 바꾸면 설정값(기본 32768)이
     * 새 창 전체를 먹어 입력 몫이 0 이 되는 경우가 있다 — 그건 압축으로도 복구되지 않는다.
     */
    private void capOutput(LlmRequest request) {
        try {
            Integer capped = ModelTokenCalibration.shared().capOutput(llmConfig, request, tokenProbe);
            if (capped != null) {
                log.info("출력 상한을 창에 맞춰 줄인다 - model: {}, max_tokens {} → {}",
                        llmConfig.getModelName(), llmConfig.requestMaxTokens(), capped);
            }
        } catch (RuntimeException e) {
            // 상한 계산은 보조 장치다 — 실패해도 설정값 그대로 보낸다
            request.setMaxTokens(null);
            log.debug("출력 상한 계산 실패 (설정값 사용): {}", e.toString());
        }
    }

    /**
     * 이 설정의 모델이 이미지 입력을 받는지. 처음 묻는 모델이면 {@link #probeImageInput()} 으로 provider 에 한 번
     * 물어 보고 블로킹한다 — 그림을 실제로 보일 자리에서만 부를 것.
     */
    public boolean supportsImageInput() {
        if (providerFor(llmConfig.getModelType()).isEmpty()) {
            return false;
        }
        return ImageInputSupport.accepts(llmConfig, this::probeImageInput);
    }

    /**
     * {@link #supportsImageInput()} 의 기다리지 않는 판 — 아는 답만 돌려주고 모르면 {@code false}, 백그라운드로 한 번 물어 둔다.
     */
    public boolean supportsImageInputWithoutWaiting() {
        if (providerFor(llmConfig.getModelType()).isEmpty()) {
            return false;
        }
        return ImageInputSupport.acceptsWithoutWaiting(llmConfig, this::probeImageInputAsync);
    }

    /** {@link #probeImageInput()} 과 같은 호출을 기다리지 않고 건다. */
    public CompletableFuture<ImageInputSupport.Verdict> probeImageInputAsync() {
        try {
            // callLLM 은 보내기 전에 출력 상한을 창에 맞추느라 창을 provider 에 블로킹으로 묻는다 — 부른 스레드(화면의
            // 읽기)에서 걸면 처음 보는 모델마다 그 조회를 기다리므로 호출 전체를 worker 에서 건다
            return LlmAsync.supplyAsync(() -> callLLM("image-input-probe", ImageInputSupport.probeRequest(),
                            UUID.randomUUID().toString(), null))
                    .thenCompose(call -> call)
                    .orTimeout(IMAGE_PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                    .handle((response, failure) -> {
                        if (failure == null) {
                            return ImageInputSupport.Verdict.ACCEPTS;
                        }
                        ImageInputSupport.Verdict verdict = ImageInputSupport.verdictOf(failure);
                        log.info("이미지 입력 확인 호출 실패 (model={}) → {}: {}", llmConfig.getModelName(), verdict, failure.toString());
                        return verdict;
                    });
        } catch (RuntimeException e) {
            return CompletableFuture.completedFuture(ImageInputSupport.Verdict.UNKNOWN);
        }
    }

    /** 작은 그림 1장을 실어 실제로 호출해 본다. 캐시를 거치지 않는다. */
    public ImageInputSupport.Verdict probeImageInput() {
        try {
            callLLM("image-input-probe", ImageInputSupport.probeRequest(), UUID.randomUUID().toString(), null)
                    .get(IMAGE_PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            return ImageInputSupport.Verdict.ACCEPTS;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return ImageInputSupport.Verdict.UNKNOWN;
        } catch (Exception e) {
            ImageInputSupport.Verdict verdict = ImageInputSupport.verdictOf(e);
            log.info("이미지 입력 확인 호출 실패 (model={}) → {}: {}", llmConfig.getModelName(), verdict, e.toString());
            return verdict;
        }
    }

    private boolean isVllm() {
        return "vllm".equalsIgnoreCase(llmConfig.getModelType());
    }

    /**
     * 이 설정의 모델 서버가 decoding processor 를 돌리는지. 처음 묻는 모델 서버면 확인을 걸고 짧게 기다린다 — 규칙을 실제로 실을
     * 호출에서만 부를 것. vllm 이 아니면 묻지 않고 {@code ABSENT}.
     */
    public DecodingProcessorSupport.Verdict decodingProcessor() {
        if (!isVllm()) {
            return DecodingProcessorSupport.Verdict.ABSENT;
        }
        return DecodingProcessorSupport.read(llmConfig, this::probeDecodingProcessorAsync);
    }

    /** {@link #decodingProcessor()} 의 기다리지 않는 판 — 모르면 {@code UNKNOWN}, 백그라운드로 한 번 물어 둔다. */
    public DecodingProcessorSupport.Verdict decodingProcessorWithoutWaiting() {
        if (!isVllm()) {
            return DecodingProcessorSupport.Verdict.ABSENT;
        }
        return DecodingProcessorSupport.readWithoutWaiting(llmConfig, this::probeDecodingProcessorAsync);
    }

    /** {@link #probeDecodingProcessor()} 와 같은 호출을 기다리지 않고 건다. */
    public CompletableFuture<DecodingProcessorSupport.Verdict> probeDecodingProcessorAsync() {
        try {
            return LlmAsync.supplyAsync(this::probeDecodingProcessor);
        } catch (RuntimeException e) {
            return CompletableFuture.completedFuture(DecodingProcessorSupport.Verdict.UNKNOWN);
        }
    }

    /** decoding processor 에 표식을 달라고 실제로 물어 본다. 캐시를 거치지 않는다. */
    public DecodingProcessorSupport.Verdict probeDecodingProcessor() {
        return probeDecodingProcessor(DECODING_PROCESSOR_PROBE_TIMEOUT);
    }

    DecodingProcessorSupport.Verdict probeDecodingProcessor(Duration timeout) {
        if (!isVllm()) {
            return DecodingProcessorSupport.Verdict.ABSENT;
        }
        try {
            String reply = vllmRequest.sendDecodingProcessorProbe(timeout);
            DecodingProcessorSupport.Verdict verdict = DecodingProcessorSupport.recordReply(llmConfig, reply);
            log.info("decoding processor 확인 (model={}) → {} plugin={} hidden={}", llmConfig.getModelName(), verdict,
                    DecodingProcessorSupport.pluginVersionOf(reply), DecodingProcessorSupport.hiddenStatesOf(reply));
            return verdict;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return DecodingProcessorSupport.Verdict.UNKNOWN;
        } catch (Exception e) {
            DecodingProcessorSupport.Verdict verdict = DecodingProcessorSupport.verdictOf(e);
            log.info("decoding processor 확인 호출 실패 (model={}) → {}: {}", llmConfig.getModelName(), verdict, e.toString());
            return verdict;
        }
    }

    /**
     * 고정된 선택지 중 하나를 고르는 판정을 forward 한 번으로 받는다 — 답 자리까지 그린 prompt 를 보내면 decoding processor 가 그 자리를
     * 이름표 logit(과 {@code head} 가 있으면 그 보정)으로 채점한다. vllm 이 아니거나 모델 형식을 모르면 빈 값이고, 호출 실패는 던진다.
     * decoding processor 가 돈다고 확인된 모델 서버에만 보낼 것 — 없는 서버는 확률 대신 아무 글이나 낸다.
     *
     * @param format {@code DecodingRulePayload#formatFor} 의 값
     * @param head   {@link DecisionHeadWeights#payload()}. null 이면 이름표 logit 만으로 채점한다(학습 전 head)
     */
    public Optional<DecisionReply> decide(String format, String system, String user, List<String> labels,
                                          Map<String, Object> head, String captureId, Duration timeout)
            throws Exception {
        return decide(format, system, List.of(), user, labels, head, captureId, null, timeout);
    }

    /**
     * {@link #decide} 를 앞 교환들({@code earlier}, user·assistant 가 번갈아) 뒤에서 — 답 자리는 언제나 prompt 의 마지막 token 이라
     * 앞머리를 cache 가 주어도 이번에 계산된다.
     *
     * @param cacheKey 대화의 cache 키 — 있으면 cache salt 와 라우팅 header 로 실어 같은 대화의 앞 요청이 cache 에 둔 앞머리를 받는다.
     *                 없으면(null) 싣지 않는다
     */
    public Optional<DecisionReply> decide(String format, String system, List<LlmMessage> earlier, String user,
                                          List<String> labels, Map<String, Object> head, String captureId,
                                          String cacheKey, Duration timeout) throws Exception {
        String prompt = isVllm() ? ChoiceReadout.render(format, system, earlier, user) : null;
        if (prompt == null) {
            return Optional.empty();
        }
        Map<String, Object> decision = new LinkedHashMap<>();
        decision.put("labels", labels);
        if (head != null) {
            decision.put("head", head);
        }
        long started = System.nanoTime();
        JsonNode reply = vllmRequest.sendDecision(prompt, decision, captureId, decisionMaxTokens(labels.size()),
                cacheKey, timeout);
        return Optional.of(DecisionReply.parse(reply, labels, (System.nanoTime() - started) / 1_000_000));
    }

    /** {@link #decide} 가 받는 출력 token — 판정 prompt 가 모델 창에 드는지 잴 때 이만큼을 비워 둔다. */
    public static int decisionMaxTokens(int labels) {
        // 이름표 하나에 '=', 숫자, ',' 로 token 8~9 개가 든다(K=3 에 end token 까지 26). 모자라면 글이 잘려 skipped 가 된다
        return Math.max(64, 12 * labels + 8);
    }

    /** provider 의 판정 API 를 쓸 수 있는가 — vllm 의 Decision Head 는 이 길이 아니다({@link #decide}). */
    public boolean supportsProviderDecisions() {
        return providerFor(llmConfig.getModelType()).map(AbstractLlmProvider::supportsDecisions).orElse(false);
    }

    /** provider 의 판정 API 가 한 요청에 받는 질문의 상한. 판정 API 가 없거나 상한을 모르면 0. */
    public int maxProviderDecisionQuestions() {
        return providerFor(llmConfig.getModelType()).map(AbstractLlmProvider::maxDecisionQuestions).orElse(0);
    }

    /**
     * provider 의 판정 API 로 판정 하나 — 생성도 head 도 없이 provider 가 낸 확률이 답이다. 실패는 던진다.
     *
     * @throws UnsupportedOperationException {@link #supportsProviderDecisions()} 가 false 일 때
     */
    public DecisionAnswers decideByProvider(DecisionAsk ask, Duration timeout) {
        AbstractLlmProvider provider = providerFor(llmConfig.getModelType()).orElseThrow(this::unsupportedModelType);
        if (!provider.supportsDecisions()) {
            throw new UnsupportedOperationException("판정 API 를 지원하지 않는 provider: " + llmConfig.getModelType());
        }
        return provider.decide(ask, timeout);
    }

    /** {@link #decide} 가 {@code captureId} 로 남긴 답 자리 hidden state. vllm 이 아니면 빈 값. */
    public Optional<CapturedState> fetchCapture(String captureId, Duration timeout) throws Exception {
        if (!isVllm()) {
            return Optional.empty();
        }
        return Optional.of(vllmRequest.fetchCapture(captureId, timeout));
    }

    /**
     * 운영 호출과 같은 chat 요청으로 프롬프트 마지막 token 의 hidden state 를 읽는다 — Linear Probe 의 Training Run 의 것이다. capture
     * 는 요청을 받은 서버에만 남으므로 이 모델 서버 뒤에 서버가 여럿이면 읽어 오지 못할 수 있다. vllm 이 아니면 빈 값이고, 요청이나
     * 읽기가 실패하면 던진다.
     */
    public Optional<CapturedState> readPromptState(LlmRequest request, String captureId, Duration timeout)
            throws Exception {
        if (!isVllm()) {
            return Optional.empty();
        }
        vllmRequest.sendPromptCapture(request, captureId, timeout);
        return Optional.of(vllmRequest.fetchCapture(captureId, timeout));
    }

    /**
     * 답 자리까지 그린 prompt 의 여러 위치에서 hidden state 를 한 요청으로 읽는다 — Training Run 의 것이다. capture 는 요청을 받은
     * 서버에만 남으므로 이 모델 서버 뒤에 서버가 여럿이면 읽어 오지 못할 수 있다; 운영의 판정은 {@link #readLinking} 이다. vllm 이
     * 아니면 빈 값이고, 요청이나 읽기가 실패하면 던진다. 돌려주는 {@code positions} 의 행은 {@code offsets} 와 같은 순서다.
     *
     * @param offsets prompt 문자열의 UTF-8 byte 위치 — 그 위치를 끝으로 하는 token 의 hidden state 를 읽는다
     */
    public Optional<CapturedState> readPositions(String prompt, List<Integer> offsets, String captureId,
                                                 Duration timeout) throws Exception {
        if (!isVllm()) {
            return Optional.empty();
        }
        // 읽을 위치가 prefix cache 구간이면 서버가 그 요청을 건너뛰므로 요청마다 cache 를 가른다
        vllmRequest.sendPositions(prompt, offsets, captureId, captureId, timeout);
        return Optional.of(vllmRequest.fetchCapture(captureId, timeout));
    }

    /**
     * Linking 판정 한 번 — 답 자리까지 그린 prompt 의 위치마다 decoding processor 가 {@code head} 로 p(필요) 를 채점하고, Threshold
     * 이상인 위치(없으면 가장 높은 하나)를 응답 글로 돌려준다. vllm 이 아니면 빈 값이고, 요청이 실패하거나 답을 읽지 못하면 던진다.
     *
     * @param head      {@code DecisionHeadWeights#payload()} — 이름표 둘(필요, 아님)의 head
     * @param cacheSalt 같은 값의 요청끼리 prefix cache 를 나눈다. 읽을 위치가 cache 구간에 들어 서버가 건너뛰었으면 그 요청만 cache 를
     *                  갈라 한 번 더 보낸다
     * @param routingKey null 허용
     */
    public Optional<LinkingReply> readLinking(String prompt, List<Integer> offsets, Map<String, Object> head,
                                              double threshold, String cacheSalt, String routingKey, Duration timeout)
            throws Exception {
        if (!isVllm()) {
            return Optional.empty();
        }
        int maxTokens = VllmClient.linkingMaxTokens(offsets.size());
        LinkingReply reply = LinkingReply.parse(vllmRequest.sendLinking(prompt, offsets, head, threshold, maxTokens,
                cacheSalt, routingKey, timeout), offsets.size());
        if (reply.skipped()) {
            // 같은 글을 이미 보냈으면 답 자리까지 cache 가 준다 — 그 자리는 이번에 계산되지 않는다
            reply = LinkingReply.parse(vllmRequest.sendLinking(prompt, offsets, head, threshold, maxTokens,
                    cacheSalt + "-" + UUID.randomUUID(), routingKey, timeout), offsets.size());
        }
        if (reply.skipped()) {
            throw new IllegalStateException("decoding processor 가 위치를 읽지 못했습니다");
        }
        return Optional.of(reply);
    }

    public LlmConfig getLlmConfig() {
        return llmConfig;
    }
}

