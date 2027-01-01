package com.daquv.quviagent.llm.gemini;

import java.io.FileInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import lombok.extern.slf4j.Slf4j;

import com.daquv.quviagent.llm.auth.ApplicationDefaultCredentials;
import com.daquv.quviagent.llm.common.CustomHeaders;
import com.daquv.quviagent.llm.common.DecisionAnswers;
import com.daquv.quviagent.llm.common.DecisionAsk;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.StreamChunk;
import com.daquv.quviagent.llm.common.AbstractLlmProvider;
import com.daquv.quviagent.llm.common.LlmFailures;
import com.daquv.quviagent.llm.common.LlmHttpClient;
import com.daquv.quviagent.llm.common.LlmHttpException;
import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llm.common.ModelInfo;
import com.daquv.quviagent.llm.common.ModelOutputLimits;
import com.daquv.quviagent.llm.common.ModelListParser;
import com.google.auth.oauth2.GoogleCredentials;

@Slf4j
public class GeminiClient extends AbstractLlmProvider {

    private final GeminiSdkDelegate sdkDelegate;
    private final GeminiHttpDelegate httpDelegate;
    private final LlmHttpTransport transport;

    public GeminiClient(LlmConfig llmConfig, LlmHttpTransport transport) {
        super(llmConfig);
        this.transport = transport;

        GeminiResponseParser responseParser = new GeminiResponseParser(objectMapper);
        GeminiRequestBuilder requestBuilder = new GeminiRequestBuilder();
        LlmHttpClient httpClient = endpoints();

        if (llmConfig.getAuthType() == LlmConfig.AuthType.SERVICE_ACCOUNT) {
            String jsonKeyFile = llmConfig.getJsonKeyFile();

            if (jsonKeyFile == null || jsonKeyFile.isEmpty()) {
                throw new RuntimeException("AuthType is SERVICE_ACCOUNT but JSON Key File is not set.");
            }

            Path keyFilePath = Paths.get(jsonKeyFile);
            if (!Files.exists(keyFilePath)) {
                // 경로는 응답에 나가는 문구에 싣지 않는다 — 연결 시험이 이 메시지를 그대로 돌려준다. 운영자는 서버 로그에서 본다.
                log.warn("Gemini 서비스 계정 key 파일이 없다: {}", jsonKeyFile);
                throw new RuntimeException("Gemini service-account key file configured for this deployment does not exist.");
            }

            this.sdkDelegate = new GeminiSdkDelegate(llmConfig, responseParser, transport);
            this.httpDelegate = new GeminiHttpDelegate(llmConfig, objectMapper, httpClient, requestBuilder, responseParser);
        } else if (llmConfig.getAuthType() == LlmConfig.AuthType.ADC) {
            if (llmConfig.getGoogleCloudProject().isBlank()) {
                throw new RuntimeException("AuthType is ADC but the Google Cloud project is not set.");
            }
            this.sdkDelegate = new GeminiSdkDelegate(llmConfig, responseParser, transport);
            this.httpDelegate = new GeminiHttpDelegate(llmConfig, objectMapper, httpClient, requestBuilder, responseParser);
        } else if (llmConfig.getAuthType() == LlmConfig.AuthType.API_KEY) {
            if (llmConfig.getApiKey() == null || llmConfig.getApiKey().isEmpty()) {
                throw new RuntimeException("AuthType is API_KEY but API Key is not set.");
            }
            this.sdkDelegate = null;
            this.httpDelegate = new GeminiHttpDelegate(llmConfig, objectMapper, httpClient, requestBuilder, responseParser);
        } else {
            log.info("No authentication - Vertex AI SDK initialization skipped");
            this.sdkDelegate = null;
            this.httpDelegate = null;
        }
    }

    private LlmHttpClient endpoints() {
        return new LlmHttpClient(transport).withEndpoints(llmConfig.getUrlSpec(),
                GeminiUrls.modes(llmConfig.getModelName()));
    }

    @Override
    public CompletableFuture<LlmResponse> callModelStructured(LlmRequest request, String generationId, String workflowId) {
        log.info("Gemini API call started (structured) - model: {}", llmConfig.getModelName());

        return withProfiling("Gemini", workflowId, callGeminiApiStructured(request))
                .exceptionally(throwable -> {
                    throw LlmFailures.translate(null, "Gemini API 호출 실패: ", throwable);
                });
    }

    private CompletableFuture<LlmResponse> callGeminiApiStructured(LlmRequest request) {
        if (GeminiTranscription.applies(llmConfig, request)) {
            // 생각 설정을 싣지 않는 요청이라, 400 에 단계를 바꿔 다시 보내도 같은 요청이다.
            return callGeminiApiStructuredOnce(request);
        }
        return GeminiThinkingOff.retryOnRefusal(llmConfig, () -> callGeminiApiStructuredOnce(request));
    }

    private CompletableFuture<LlmResponse> callGeminiApiStructuredOnce(LlmRequest request) {
        // SERVICE_ACCOUNT·ADC -> SDK
        if (llmConfig.usesGoogleCloudCredentials()) {
            if (this.sdkDelegate == null) {
                return CompletableFuture.failedFuture(
                    new RuntimeException("Google Gen AI Client is not initialized."));
            }
            return sdkDelegate.callStructured(request);
        }

        // API_KEY -> HTTP
        if (this.httpDelegate == null) {
            return CompletableFuture.failedFuture(
                    new RuntimeException("Gemini HTTP delegate is not initialized."));
        }
        return httpDelegate.callStructured(request);
    }

    @Override
    public CompletableFuture<LlmResponse> callModelStructuredStream(LlmRequest request,
            Consumer<StreamChunk> onChunk, String generationId, String workflowId) {
        log.info("Gemini API stream call started - model: {}", llmConfig.getModelName());

        return withProfiling("Gemini", workflowId, callGeminiApiStructuredStream(request, onChunk))
                .exceptionally(throwable -> {
                    throw LlmFailures.translate(null, "Gemini API stream 호출 실패: ", throwable);
                });
    }

    private CompletableFuture<LlmResponse> callGeminiApiStructuredStream(LlmRequest request, Consumer<StreamChunk> onChunk) {
        return GeminiThinkingOff.retryOnRefusal(llmConfig, () -> callGeminiApiStructuredStreamOnce(request, onChunk));
    }

    private CompletableFuture<LlmResponse> callGeminiApiStructuredStreamOnce(LlmRequest request,
            Consumer<StreamChunk> onChunk) {
        if (llmConfig.usesGoogleCloudCredentials()) {
            if (this.sdkDelegate == null) {
                return CompletableFuture.failedFuture(
                    new RuntimeException("Google Gen AI Client is not initialized."));
            }
            return sdkDelegate.callStructuredStream(request, onChunk, objectMapper);
        }
        if (this.httpDelegate == null) {
            return CompletableFuture.failedFuture(
                    new RuntimeException("Gemini HTTP delegate is not initialized."));
        }
        return httpDelegate.callStructuredStream(request, onChunk);
    }

    /**
     * Generative Language API {@code models.list} — 모델 id 와 {@code inputTokenLimit} 을 한 번에 준다.
     * 연결 테스트와 context window 조회가 이 하나를 공유한다(타임아웃만 호출 측이 정한다).
     * {@code models/} 접두어는 파서가 떼어 설정({@code llm_model_name}) 과 같은 축으로 맞춘다.
     * 기본 페이지 크기(50)로는 설정 모델이 다음 페이지로 밀릴 수 있어 {@code pageSize=1000} 로 받는다.
     *
     * <p>인증은 API_KEY 가 {@code x-goog-api-key} header, SERVICE_ACCOUNT·ADC 가 generative-language scope OAuth
     * Bearer 다. (추론은 Vertex AI 백엔드지만 Vertex 쪽 모델 메타데이터는 토큰 한도를 반환하지
     * 않음 — 실측. 한도는 모델 고유값이라 Generative Language API 로 조회한다.)
     */
    @Override
    public List<ModelInfo> fetchModels(Duration timeout) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Accept", "application/json");
        String url;
        if (llmConfig.usesGoogleCloudCredentials()) {
            // config.url 은 Vertex 계열 endpoint 라 base 도출에 쓰지 않고 generativelanguage 고정 host.
            url = "https://generativelanguage.googleapis.com/v1beta/models?pageSize=1000";
            headers.put("Authorization", "Bearer " + serviceAccountToken());
        } else {
            return fetchModelsByApiKey(headers, timeout);
        }
        CustomHeaders.apply(headers, llmConfig);
        return ModelListParser.geminiStyle(objectMapper, endpoints().get(url, headers, timeout));
    }

    private List<ModelInfo> fetchModelsByApiKey(Map<String, String> headers, Duration timeout) {
        headers.put(GeminiHttpDelegate.API_KEY_HEADER, llmConfig.getApiKey());
        CustomHeaders.apply(headers, llmConfig);
        String url = llmConfig.getUrl();
        try {
            return ModelListParser.geminiStyle(objectMapper,
                    endpoints().get(GeminiUrls.models(url) + "?pageSize=1000", headers, timeout));
        } catch (LlmHttpException e) {
            // gateway 는 v1beta 의 목록을 열지 않고 /v1/models 하나로 모든 공급자의 목록을 주기도 한다.
            Optional<String> gateway = GeminiUrls.gatewayModels(url);
            if (gateway.isEmpty() || (e.getStatusCode() != 404 && e.getStatusCode() != 405)) {
                throw e;
            }
            return ModelListParser.geminiGatewayStyle(objectMapper, endpoints().get(gateway.get(), headers, timeout));
        }
    }

    /**
     * 목록으로 창을 얻지 못하면 단건({@code GET …/models/{model}})으로 다시 묻는다 — 게이트웨이는 목록에 모델 항목을 싣지 않고도
     * 단건에는 {@code inputTokenLimit} 을 돌려주는 경우가 있다. 단건도 못 얻으면 empty(호출 측이 화면에 알린다).
     */
    @Override
    public Optional<Integer> fetchContextWindow() {
        Optional<Integer> listed = super.fetchContextWindow();
        if (listed.isPresent() || !supportsContextWindowFetch()) {
            return listed;
        }
        try {
            Optional<ModelInfo> single = fetchModel(LlmHttpClient.METADATA_TIMEOUT);
            ModelOutputLimits.record(llmConfig, single.map(ModelInfo::outputLimit).filter(l -> l != null && l > 0));
            return single.map(ModelInfo::contextWindow).filter(w -> w != null && w > 0);
        } catch (Exception e) {
            log.debug("Gemini 모델 단건 조회 실패 (무시) — error: {}", e.toString());
            return Optional.empty();
        }
    }

    // fetchModels 와 같은 주소·인증 — 끝만 모델 하나를 가리킨다
    private Optional<ModelInfo> fetchModel(Duration timeout) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Accept", "application/json");
        String url;
        if (llmConfig.usesGoogleCloudCredentials()) {
            url = "https://generativelanguage.googleapis.com/v1beta/models/" + llmConfig.getModelName();
            headers.put("Authorization", "Bearer " + serviceAccountToken());
        } else {
            url = GeminiUrls.modelUrl(llmConfig.getUrl(), llmConfig.getModelName());
            headers.put(GeminiHttpDelegate.API_KEY_HEADER, llmConfig.getApiKey());
        }
        CustomHeaders.apply(headers, llmConfig);
        return ModelListParser.geminiModel(objectMapper,
                endpoints().get(url, headers, timeout));
    }

    /**
     * googleSearch 를 켠 generateContent 한 번을 SERVICE_ACCOUNT·ADC 연결이 쓰는 SDK client(Vertex AI)로 보내고 응답 JSON 을
     * 돌려준다. 둘 다 아니면 {@link IllegalStateException} — API_KEY 연결은 HTTP 로 부른다. 실패는
     * RuntimeException({@code LlmException} 계층 포함)이다.
     */
    public String googleSearchWithServiceAccount(String model, String query, int maxTokens) {
        if (sdkDelegate == null) {
            throw new IllegalStateException("Gemini connection is not authenticated by Google Cloud credentials.");
        }
        return sdkDelegate.googleSearch(model, query, maxTokens);
    }

    /** HTTP 경로(API_KEY)만 센다 — SERVICE_ACCOUNT·ADC 는 SDK 경로라 근사로 간다. */
    @Override
    public int countInputTokens(LlmRequest request) {
        if (!supportsTokenCount()) {
            return super.countInputTokens(request);
        }
        try {
            return httpDelegate.countTokens(request);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Gemini countTokens 실패: " + e.getMessage(), e);
        }
    }

    @Override
    public boolean supportsTokenCount() {
        return llmConfig.getAuthType() == LlmConfig.AuthType.API_KEY && httpDelegate != null;
    }

    /** Decisions API — AI Studio API key(HTTP 경로)로만. SERVICE_ACCOUNT·ADC 의 Google Cloud 쪽은 아직 판정 API 가 없다. */
    @Override
    public DecisionAnswers decide(DecisionAsk ask, Duration timeout) {
        if (!supportsDecisions()) {
            return super.decide(ask, timeout);
        }
        long started = System.nanoTime();
        try {
            return new DecisionAnswers(httpDelegate.decide(ask, timeout), (System.nanoTime() - started) / 1_000_000);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Gemini 판정 실패: " + e.getMessage(), e);
        }
    }

    @Override
    public boolean supportsDecisions() {
        return llmConfig.getAuthType() == LlmConfig.AuthType.API_KEY && httpDelegate != null;
    }

    @Override
    public int maxDecisionQuestions() {
        return supportsDecisions() ? 1000 : 0;
    }

    /** NONE(무인증)만 미지원 — 목록 조회에 API key 든 SA 토큰이든 인증이 필요하다. */
    @Override
    public boolean supportsContextWindowFetch() {
        return llmConfig.getAuthType() != LlmConfig.AuthType.NONE;
    }

    /** {@link #supportsContextWindowFetch()} 와 동일 — 같은 목록 조회를 쓰므로 조건도 같다. */
    @Override
    public boolean supportsModelListing() {
        return llmConfig.getAuthType() != LlmConfig.AuthType.NONE;
    }

    /** SA 키 또는 서버 계정(ADC)으로 generative-language scope 액세스 토큰 발급. 실패는 그대로 전파(진단 경로). */
    private String serviceAccountToken() {
        if (llmConfig.getAuthType() == LlmConfig.AuthType.ADC) {
            try {
                GoogleCredentials credentials = ApplicationDefaultCredentials.load(ApplicationDefaultCredentials.GOOGLE_DEFAULT,
                        llmConfig.getGoogleCloudProject(), "https://www.googleapis.com/auth/generative-language");
                return credentials.refreshAccessToken().getTokenValue();
            } catch (IOException e) {
                throw new RuntimeException("서버 계정(ADC) 토큰 발급 실패: " + e.getMessage(), e);
            }
        }
        try (FileInputStream fis = new FileInputStream(llmConfig.getJsonKeyFile())) {
            return GoogleCredentials.fromStream(fis)
                    .createScoped(List.of("https://www.googleapis.com/auth/generative-language"))
                    .refreshAccessToken().getTokenValue();
        } catch (Exception e) {
            throw new RuntimeException("Service Account 토큰 발급 실패: " + e.getMessage(), e);
        }
    }
}
