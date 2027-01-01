package com.daquv.quviagent.llm.vllm;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

import lombok.extern.slf4j.Slf4j;

import com.fasterxml.jackson.databind.JsonNode;

import com.daquv.quviagent.llm.common.DecisionHeadWeights;
import com.daquv.quviagent.llm.common.CapturedState;
import com.daquv.quviagent.llm.common.CustomHeaders;
import com.daquv.quviagent.llm.common.DecodingProcessorSupport;
import com.daquv.quviagent.llm.common.BodyOverrides;
import com.daquv.quviagent.llm.egress.EgressTls;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.StreamChunk;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.llm.dto.VllmResponseDto;
import com.daquv.quviagent.llm.common.AbstractLlmProvider;
import com.daquv.quviagent.llm.common.LlmHttpClient;
import com.daquv.quviagent.llm.common.LlmFailures;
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
public class VllmClient extends AbstractLlmProvider {

    /** {@link #sendPositions} 가 받는 출력 token — 글은 받고 버린다. */
    public static final int POSITIONS_MAX_TOKENS = 1;

    // 고른 위치 하나에 `1234=0.55,` 로 token 10 개 안팎이 든다(숫자를 한 자리씩 끊는 tokenizer). 상한을 넘게 고르면 글이 잘려 판정이
    // 아니다 — 그만큼 고르는 판정은 이미 다음 단계의 prompt 를 넘친다
    private static final int LINKING_TOKENS_PER_PICK = 12;
    public static final int LINKING_MAX_PICKS = 256;

    /** Linking 판정 요청이 받는 출력 token — 판정 prompt 가 모델 창에 드는지 잴 때 이만큼을 비워 둔다. */
    public static int linkingMaxTokens(int candidates) {
        return 16 + LINKING_TOKENS_PER_PICK * Math.min(Math.max(candidates, 1), LINKING_MAX_PICKS);
    }

    protected final LlmHttpClient httpClient;
    protected final VllmRequestBuilder requestBuilder;
    protected final VllmResponseParser responseParser;

    public VllmClient(LlmConfig llmConfig, LlmHttpTransport transport) {
        this(llmConfig, transport, insecureTlsEnabled(),
                List.of(OpenAiUrlNormalizer::chatCompletions, OpenAiUrlNormalizer::models,
                        OpenAiUrlNormalizer::vllmTokenize, OpenAiUrlNormalizer::completions));
    }

    /**
     * @param insecureTls 이 endpoint 의 TLS 검증을 건너뛰나 — 내부망 endpoint 만 참일 수 있다
     * @param urlModes 이 client 가 운영자 주소에서 endpoint 를 만드는 규칙 — 다음 후보로 보낼 때 그 후보에도 적용한다
     */
    protected VllmClient(LlmConfig llmConfig, LlmHttpTransport transport, boolean insecureTls,
                         List<UnaryOperator<String>> urlModes) {
        super(llmConfig);
        this.httpClient = new LlmHttpClient(
                transport,
                LlmHttpClient.Options.DEFAULT
                        .withVersion(HttpClient.Version.HTTP_1_1).withByteArrayBody().withInsecureTls(insecureTls),
                transport.signerFor(llmConfig))
                .withEndpoints(llmConfig.getUrlSpec(), urlModes);
        this.requestBuilder = new VllmRequestBuilder(objectMapper);
        this.responseParser = new VllmResponseParser(objectMapper);
    }

    /**
     * 내부망 LLM 엔드포인트(vLLM/gateway/vertex-endpoint)의 TLS 검증 skip 여부.
     * 통합 egress 설정 {@code app.egress.insecure-tls}=true 일 때만 켜진다. 기본 false(검증).
     *
     * <p>고객사 사내 CA·self-signed gateway 대응. 검증 skip 은 클라우드 공인 CA provider
     * (claude/gpt/gemini/openrouter)에는 적용되지 않는다(그쪽은 no-arg {@code LlmHttpClient} 로 항상
     * 검증). 내부망 provider 전용 검증 skip 을 quvi egress 와 공유하는 단일 설정({@code app.egress.insecure-tls})으로 통일.
     */
    protected static boolean insecureTlsEnabled() {
        return EgressTls.insecureEnabled();
    }

    @Override
    public CompletableFuture<LlmResponse> callModelStructuredStream(LlmRequest request,
            Consumer<StreamChunk> onChunk, String generationId, String workflowId) {
        return LlmAsync.supplyAsync(() -> {
            try {
                logRequestDetails(request);

                Map<String, Object> requestBody = buildRequestBody(request, true);

                long startTime = System.currentTimeMillis();
                String requestBodyStr = objectMapper.writeValueAsString(requestBody);
                String requestUrl = buildRequestUrl();

                int streamBodyLength = requestBodyStr.length();
                log.debug("vLLM stream request body length: {}", streamBodyLength);

                Map<String, String> headers = CustomHeaders.applyCacheKey(buildHeaders(true), llmConfig,
                        request.getCacheKey());

                OpenAiStreamAccumulator acc = new OpenAiStreamAccumulator(objectMapper, "vllm", onChunk);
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

                double elapsedTime = (System.currentTimeMillis() - startTime) / 1000.0;
                if (workflowId != null) {
                    log.info("VLLM stream profiling completed - workflowId: {}, elapsedTime: {}s, doneSeen: {}",
                            workflowId, String.format("%.3f", elapsedTime), doneSeen[0]);
                }

                logResponseSummary("vLLM", llmResponse);
                return llmResponse;

            } catch (Exception e) {
                throw LlmFailures.translateCall("vLLM stream call failed", e);
            }
        });
    }

    @Override
    public CompletableFuture<LlmResponse> callModelStructured(LlmRequest request, String generationId,
            String workflowId) {
        return LlmAsync.supplyAsync(() -> {
            try {
                logRequestDetails(request);

                Map<String, Object> requestBody = buildRequestBody(request, false);

                long startTime = System.currentTimeMillis();
                String requestBodyStr = objectMapper.writeValueAsString(requestBody);
                String requestUrl = buildRequestUrl();

                int bodyLength = requestBodyStr.length();
                log.debug("vLLM request body length: {}", bodyLength);

                Map<String, String> headers = CustomHeaders.applyCacheKey(buildHeaders(false), llmConfig,
                        request.getCacheKey());

                String responseBody = httpClient.post(requestUrl, requestBodyStr, headers);

                int responseLength = responseBody != null ? responseBody.length() : 0;
                log.debug("vLLM HTTP response body length: {}", responseLength);

                VllmResponseDto responseDto = objectMapper.readValue(responseBody, VllmResponseDto.class);
                LlmResponse llmResponse = responseParser.parseStructured(responseDto, responseBody);

                double elapsedTime = (System.currentTimeMillis() - startTime) / 1000.0;
                if (workflowId != null) {
                    log.info("VLLM profiling completed - workflowId: {}, elapsedTime: {}s",
                            workflowId, String.format("%.3f", elapsedTime));
                }

                logResponseSummary("vLLM", llmResponse);

                return llmResponse;

            } catch (Exception e) {
                throw LlmFailures.translateCall("vLLM call failed", e);
            }
        });
    }

    /**
     * 요청 URL을 구성합니다. 서브클래스에서 오버라이드 가능.
     */
    protected String buildRequestUrl() {
        return OpenAiUrlNormalizer.chatCompletions(llmConfig.getUrl());
    }

    /**
     * vLLM 서버의 {@code /v1/models} — 서빙 모델 id 와 context window({@code max_model_len},
     * 서버 {@code --max-model-len} 기동 옵션 반영)를 한 번에 준다. 연결 테스트와 context window
     * 조회가 이 하나를 공유한다(타임아웃만 호출 측이 정한다).
     *
     * <p>주의: managed endpoint 를 가리키는 서브클래스는 {@code /v1/models} 가 없으므로 반드시
     * override 로 막는다 — 현재 해당하는 것은 {@code VertexClient} 하나다.
     */
    @Override
    public List<ModelInfo> fetchModels(Duration timeout) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Accept", "application/json");
        // vLLM 서버가 --api-key 로 기동된 경우
        if (llmConfig.getApiKey() != null && !llmConfig.getApiKey().isEmpty()) {
            headers.put("Authorization", "Bearer " + llmConfig.getApiKey());
        }
        CustomHeaders.apply(headers, llmConfig);
        return ModelListParser.openAiStyle(objectMapper,
                httpClient.get(OpenAiUrlNormalizer.models(llmConfig.getUrl()), headers, timeout));
    }

    @Override
    public boolean supportsContextWindowFetch() {
        return true;
    }

    /**
     * vLLM 의 {@code POST /tokenize} — 본 호출과 같은 chat template 으로 센다. 그래서 본문은 본 호출의
     * 것에서 template 이 읽는 칸만 옮긴다(나머지 칸은 서버 버전에 따라 거부된다).
     */
    @Override
    public int countInputTokens(LlmRequest request) {
        try {
            Map<String, Object> full = buildRequestBody(request, false);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("model", full.get("model"));
            body.put("messages", full.get("messages"));
            if (full.get("tools") != null) {
                body.put("tools", full.get("tools"));
            }
            if (full.get("chat_template_kwargs") != null) {
                body.put("chat_template_kwargs", full.get("chat_template_kwargs"));
            }
            body.put("add_generation_prompt", true);
            // 운영자 body 조정은 고른 뒤에 다시 얹는다 — 조정이 더하거나 바꾼 칸(chat_template 등)도 template 이 읽으니,
            // 빠지면 본 호출과 다른 입력을 세어 출력 상한 계산이 어긋난다
            BodyOverrides.apply(body, llmConfig);
            Map<String, String> headers = buildHeaders(false);
            String response = httpClient.post(OpenAiUrlNormalizer.vllmTokenize(llmConfig.getUrl()),
                    objectMapper.writeValueAsString(body), headers, LlmHttpClient.METADATA_TIMEOUT);
            int count = objectMapper.readTree(response).path("count").asInt(-1);
            if (count < 0) {
                throw new IllegalStateException("/tokenize 응답에 count 가 없음");
            }
            return count;
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("vLLM /tokenize 실패: " + e.getMessage(), e);
        }
    }

    /**
     * decoding processor 확인 요청 한 번 — {@code POST …/v1/completions}. 2xx 면 {@code choices[0].text}, 그 칸이 글이 아니면
     * null 이다. 2xx 가 아니면 다른 호출과 같은 예외로 던진다.
     */
    public String sendDecodingProcessorProbe(Duration timeout) throws Exception {
        // 운영자가 vllm_xargs 를 null 로 빼 두었으면 본 호출에서도 빠진다 — 확인도 같은 조정을 거쳐야 실리지 않을 규칙을 '돈다' 고 읽지 않는다
        Map<String, Object> body = BodyOverrides.apply(
                DecodingProcessorSupport.probeBody(llmConfig.getModelName()), llmConfig);
        String response = httpClient.post(OpenAiUrlNormalizer.completions(llmConfig.getUrl()),
                objectMapper.writeValueAsString(body), buildHeaders(false), timeout);
        JsonNode text = objectMapper.readTree(response).path("choices").path(0).path("text");
        return text.isTextual() ? text.asText() : null;
    }

    /**
     * 판정 요청 하나 — 답 자리까지 그린 prompt 와 decoding processor 가 읽는 {@code decision} 을 보내고 응답을 그대로 돌려준다.
     * processor 는 답 자리를 채점해 확률을 글로 적게 하므로 {@code maxTokens} 는 그 글이 들어갈 만큼이어야 한다.
     *
     * @param captureId 있으면 답 자리의 hidden state 를 이 이름으로 남기게 한다 — {@link #fetchCapture} 로 읽는다
     */
    public JsonNode sendDecision(String prompt, Map<String, Object> decision, String captureId, int maxTokens,
                                 Duration timeout) throws Exception {
        return sendDecision(prompt, decision, captureId, maxTokens, null, timeout);
    }

    /** @param cacheKey 있으면 cache salt 이자 라우팅 header — 같은 키의 요청끼리 prefix cache 를 나눈다. 없으면 null */
    public JsonNode sendDecision(String prompt, Map<String, Object> decision, String captureId, int maxTokens,
                                 String cacheKey, Duration timeout) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", llmConfig.getModelName());
        body.put("prompt", prompt);
        body.put("max_tokens", maxTokens);
        body.put("temperature", 0);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("decision", decision);
        if (captureId != null) {
            payload.put("capture", captureId);
        }
        body.put("vllm_xargs", Map.of(DecodingProcessorSupport.XARGS_KEY, objectMapper.writeValueAsString(payload)));
        // 운영자 body 조정이 max_tokens 를 줄이면 판정 글이 잘린다 — 조정 뒤에 다시 얹는다. vllm_xargs 는 조정을 따른다: 확인(probe)도
        // 같은 조정을 거치므로, 그것을 바꾼 배포는 processor 가 없다고 읽혀 판정 요청이 애초에 나가지 않는다
        if (cacheKey != null) {
            body.put("cache_salt", cacheKey);
        }
        Map<String, Object> adjusted = new LinkedHashMap<>(BodyOverrides.apply(body, llmConfig));
        adjusted.put("max_tokens", body.get("max_tokens"));
        if (cacheKey != null) {
            adjusted.put("cache_salt", cacheKey);
        }
        String response = httpClient.post(OpenAiUrlNormalizer.completions(llmConfig.getUrl()),
                objectMapper.writeValueAsString(adjusted),
                CustomHeaders.applyCacheKey(buildHeaders(false), llmConfig, cacheKey), timeout);
        return objectMapper.readTree(response);
    }

    /**
     * Linking 판정 요청 한 번 — 위치마다 decoding processor 가 {@code head} 로 p(필요) 를 채점하고, 고른 위치를 글로 적는다. 답은 이
     * 응답이 전부라 서버에 남는 것이 없다.
     *
     * @param cacheSalt  같은 값의 요청끼리만 prefix cache 를 나눈다
     * @param routingKey 있으면 cache 라우팅 header 에 싣는다 — 앞머리를 cache 에 둔 서버로 간다. 없으면 null
     */
    public JsonNode sendLinking(String prompt, List<Integer> offsets, Map<String, Object> head, double threshold,
                                int maxTokens, String cacheSalt, String routingKey, Duration timeout) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", llmConfig.getModelName());
        body.put("prompt", prompt);
        body.put("max_tokens", maxTokens);
        body.put("temperature", 0);
        body.put("cache_salt", cacheSalt);
        Map<String, Object> linking = new LinkedHashMap<>();
        linking.put("threshold", threshold);
        linking.put("head", head);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("positions", offsets);
        payload.put("linking", linking);
        body.put("vllm_xargs", Map.of(DecodingProcessorSupport.XARGS_KEY, objectMapper.writeValueAsString(payload)));
        Map<String, Object> adjusted = new LinkedHashMap<>(BodyOverrides.apply(body, llmConfig));
        adjusted.put("max_tokens", body.get("max_tokens"));
        adjusted.put("cache_salt", cacheSalt);
        String response = httpClient.post(OpenAiUrlNormalizer.completions(llmConfig.getUrl()),
                objectMapper.writeValueAsString(adjusted),
                CustomHeaders.applyCacheKey(buildHeaders(false), llmConfig, routingKey), timeout);
        return objectMapper.readTree(response);
    }

    /**
     * prompt 의 여러 위치에서 hidden state 를 읽는 요청 한 번 — 글은 한 token 만 받고 버린다. 위치는 prompt 문자열의 UTF-8 byte
     * 위치이고, 읽은 값은 {@link #fetchCapture} 로 가져온다.
     *
     * @param cacheSalt 같은 값의 요청끼리만 prefix cache 를 나눈다
     */
    public void sendPositions(String prompt, List<Integer> offsets, String captureId, String cacheSalt,
                              Duration timeout) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", llmConfig.getModelName());
        body.put("prompt", prompt);
        body.put("max_tokens", POSITIONS_MAX_TOKENS);
        body.put("temperature", 0);
        body.put("cache_salt", cacheSalt);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("capture", captureId);
        payload.put("positions", offsets);
        body.put("vllm_xargs", Map.of(DecodingProcessorSupport.XARGS_KEY, objectMapper.writeValueAsString(payload)));
        Map<String, Object> adjusted = new LinkedHashMap<>(BodyOverrides.apply(body, llmConfig));
        adjusted.put("max_tokens", body.get("max_tokens"));
        adjusted.put("cache_salt", cacheSalt);
        httpClient.post(OpenAiUrlNormalizer.completions(llmConfig.getUrl()), objectMapper.writeValueAsString(adjusted),
                buildHeaders(false), timeout);
    }

    /**
     * 운영의 agent 호출과 같은 chat 요청 한 번으로 프롬프트 마지막 token 의 hidden state 를 {@code captureId} 로 남기게 한다 — 글은 한
     * token 만 받고 버린다. 읽기는 {@link #fetchCapture}. Prefill Judge 가 판별하는 자리가 이 위치라 Linear Probe 는 여기서 배운다.
     */
    public void sendPromptCapture(LlmRequest request, String captureId, Duration timeout) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>(buildRequestBody(request, false));
        body.put("max_tokens", POSITIONS_MAX_TOKENS);
        body.put("temperature", 0);
        // 프롬프트 마지막 token 은 prefix cache 가 있어도 계산되지만, 같은 예제를 다시 보내는 run 끼리 서버 상태를 나누지 않는다
        body.put("cache_salt", captureId);
        body.put("vllm_xargs", Map.of(DecodingProcessorSupport.XARGS_KEY,
                objectMapper.writeValueAsString(Map.of("capture", captureId))));
        httpClient.post(buildRequestUrl(), objectMapper.writeValueAsString(body), buildHeaders(false), timeout);
    }

    /**
     * 판정 요청이 남긴 hidden state 를 읽는다 — 모델 서버의 {@code GET /quvllm/capture/{id}}. 한 번 읽으면 서버에서 지워진다.
     * capture 는 요청을 받은 서버에만 있으므로, 앞에 gateway 가 있으면 그 경로를 같은 서버로 보내야 한다 — Training Run 만 읽는다.
     */
    public CapturedState fetchCapture(String captureId, Duration timeout) throws Exception {
        String response = httpClient.get(OpenAiUrlNormalizer.quvllmCapture(llmConfig.getUrl(), captureId),
                buildHeaders(false), timeout);
        JsonNode node = objectMapper.readTree(response);
        JsonNode h = node.path("h");
        float[] hidden = null;
        if (h.isTextual()) {
            hidden = DecisionHeadWeights.decode(h.asText());
            if (node.path("dim").isInt() && node.path("dim").asInt() != hidden.length) {
                throw new IllegalStateException("capture 의 dim 과 h 길이가 다름");
            }
        }
        JsonNode rows = node.path("positions");
        CapturedState.PositionRows positions = rows.isObject() ? positionRows(rows) : null;
        if (hidden == null && positions == null) {
            throw new IllegalStateException("capture 응답에 h 가 없음");
        }
        JsonNode logits = node.path("labelLogits");
        double[] labelLogits = null;
        if (logits.isArray()) {
            labelLogits = new double[logits.size()];
            for (int i = 0; i < labelLogits.length; i++) {
                labelLogits[i] = logits.get(i).asDouble();
            }
        }
        return new CapturedState(hidden, labelLogits, positions);
    }

    // h 는 [위치 수 × dim] 을 행 우선으로 편 base64 float32 다
    private static CapturedState.PositionRows positionRows(JsonNode node) {
        int dim = node.path("dim").asInt(0);
        JsonNode ends = node.path("ends");
        if (dim <= 0 || !ends.isArray() || !node.path("h").isTextual()) {
            throw new IllegalStateException("capture 의 positions 모양이 맞지 않음");
        }
        float[] flat = DecisionHeadWeights.decode(node.path("h").asText());
        int n = ends.size();
        if (flat.length != n * dim) {
            throw new IllegalStateException("capture 의 positions 길이가 맞지 않음: " + flat.length + " != " + n + "×" + dim);
        }
        float[][] rows = new float[n][];
        int[] endAt = new int[n];
        for (int i = 0; i < n; i++) {
            rows[i] = Arrays.copyOfRange(flat, i * dim, (i + 1) * dim);
            endAt[i] = ends.get(i).asInt();
        }
        return new CapturedState.PositionRows(rows, endAt);
    }

    /** 생각 수준을 읽는 모델인가 — 계열이 어느 수준에도 아무 칸을 싣지 않으면(늘 추론하는 checkpoint) 읽지 않는다(LLM-A8). */
    public static boolean readsEffort(LlmConfig llmConfig) {
        return VllmReasoningFamily.of(llmConfig).readsEffort();
    }

    @Override
    public boolean supportsTokenCount() {
        return true;
    }

    @Override
    public boolean supportsModelListing() {
        return true;
    }

    /**
     * 요청 헤더를 구성합니다. 서브클래스에서 오버라이드 가능.
     */
    protected Map<String, String> buildHeaders(boolean streaming) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type", "application/json; charset=UTF-8");
        headers.put("Accept", streaming ? "text/event-stream" : "application/json");
        headers.put("User-Agent", "Java-HttpClient/17");
        // 키 없이 띄운 vLLM 이 흔해 키가 있을 때만 싣는다. custom header 보다 먼저 넣어 그쪽이 덮을 수 있게 둔다.
        if (llmConfig.getApiKey() != null && !llmConfig.getApiKey().isEmpty()) {
            headers.put("Authorization", "Bearer " + llmConfig.getApiKey());
        }

        return CustomHeaders.apply(headers, llmConfig);
    }

    // 운영자 body 조정이 걸리는 단일 지점 — /tokenize 도 여기서 받아야 본 호출과 같은 template 입력으로 센다.
    private Map<String, Object> buildRequestBody(LlmRequest request, boolean stream) throws Exception {
        return BodyOverrides.apply(requestBuilder.buildStructuredRequest(llmConfig, request, stream), llmConfig);
    }

    private void logRequestDetails(LlmRequest request) {
        logRequestSummary("vLLM", request);

        if (request.getSystemPrompt() != null && !request.getSystemPrompt().isBlank()) {
            int systemLength = request.getSystemPrompt().length();
            log.debug("vLLM System Prompt length: {}", systemLength);
        }

        for (int i = request.getMessages().size() - 1; i >= 0; i--) {
            LlmMessage msg = request.getMessages().get(i);
            if ("user".equals(msg.getRole())) {
                int userLength = bodyLength(msg.getContent());
                log.debug("vLLM User Prompt length: {}", userLength);
                break;
            }
        }

        // tool 이름은 logRequestSummary 가 INFO 로 남긴다. 정의 전문은 조립된 LLM 입력이라 DEBUG 에서만 직렬화한다.
        if (request.hasTools() && log.isDebugEnabled()) {
            StringBuilder toolSb = new StringBuilder("vLLM Tool Definitions:");
            for (ToolDefinition toolDef : request.getTools()) {
                toolSb.append("\n  - ").append(toolDef.getName());
                if (toolDef.getDescription() != null) {
                    toolSb.append(": ").append(toolDef.getDescription());
                }
                if (toolDef.getParameters() != null) {
                    try {
                        toolSb.append("\n    parameters: ")
                              .append(objectMapper.writeValueAsString(toolDef.getParameters()));
                    } catch (Exception e) {
                        toolSb.append("\n    parameters: (serialization error)");
                    }
                }
            }
            log.debug(toolSb.toString());
        }
    }
}
