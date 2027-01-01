package com.daquv.quviagent.llm.gemini;

import java.io.FileInputStream;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import lombok.extern.slf4j.Slf4j;

import com.daquv.quviagent.llm.auth.ApplicationDefaultCredentials;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.StreamChunk;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.llm.dto.content.AudioPart;
import com.daquv.quviagent.llm.dto.content.ImagePart;
import com.daquv.quviagent.llm.dto.content.LlmContent;
import com.daquv.quviagent.llm.dto.content.TextPart;
import com.daquv.quviagent.llm.common.ContextOverflowException;
import com.daquv.quviagent.llm.common.CustomHeaders;
import com.daquv.quviagent.llm.common.ImagesUnsupportedException;
import com.daquv.quviagent.llm.common.LlmException;
import com.daquv.quviagent.llm.common.LlmAbortScope;
import com.daquv.quviagent.llm.common.LlmCallGate;
import com.daquv.quviagent.llm.common.LlmErrorTaxonomy;
import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llm.dto.ToolChoice;
import com.daquv.quviagent.llm.util.LlmAsync;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.ObjectMapper;

import com.google.auth.oauth2.GoogleCredentials;
import com.google.auth.oauth2.ServiceAccountCredentials;
import com.google.genai.Client;
import com.google.genai.errors.ApiException;
import com.google.genai.ResponseStream;
import com.google.genai.types.Content;
import com.google.genai.types.FunctionCall;
import com.google.genai.types.FunctionCallingConfig;
import com.google.genai.types.FunctionCallingConfigMode;
import com.google.genai.types.FunctionDeclaration;
import com.google.genai.types.FunctionResponse;
import com.google.genai.types.GenerateContentConfig;
import com.google.genai.types.GenerateContentResponse;
import com.google.genai.types.GoogleSearch;
import com.google.genai.types.HttpOptions;
import com.google.genai.types.Part;
import com.google.genai.types.ThinkingConfig;
import com.google.genai.types.Tool;
import com.google.genai.types.ToolConfig;
import static com.daquv.quviagent.llm.common.LlmBodyLog.bodyLength;

@Slf4j
class GeminiSdkDelegate {

    private static final String PROVIDER = "gemini";

    private final LlmConfig llmConfig;
    private final GeminiResponseParser responseParser;
    private final LlmHttpTransport transport;

    // trap: transport 가 key file 하나(header 조합 하나)에 하나를 두고 모든 GeminiClient 가 나눠 쓴다 — 한 client 가 닫으면
    // 다른 node 의 호출이 끊긴다.
    record SdkClient(Client client, String projectId) {
    }

    GeminiSdkDelegate(LlmConfig llmConfig, GeminiResponseParser responseParser, LlmHttpTransport transport) {
        this.llmConfig = llmConfig;
        this.responseParser = responseParser;
        this.transport = transport;
    }

    // 첫 호출에서 꺼낸다 — LlmClient 는 modelType 과 무관하게 GeminiClient 를 만들므로, 생성자에서 빌드하면 vertex 설정도
    // node 마다 key file 을 읽고 SDK client 를 빌드한다.
    private SdkClient sdk() {
        Map<String, String> headers = clientHeaders(llmConfig);
        if (llmConfig.getAuthType() == LlmConfig.AuthType.ADC) {
            // key file 이 없어 project 가 자리를 가른다
            String project = llmConfig.getGoogleCloudProject();
            return transport.keyFileScoped(List.of(SdkClient.class, headers, project), "",
                    () -> openWithApplicationDefault(ApplicationDefaultCredentials.GOOGLE_DEFAULT, project, headers));
        }
        String jsonKeyFile = llmConfig.getJsonKeyFile();
        return transport.keyFileScoped(List.of(SdkClient.class, headers), jsonKeyFile,
                () -> open(jsonKeyFile, headers));
    }

    // client 는 key file 마다 하나라 요청마다 다른 cache 라우팅 키는 여기 싣지 못한다 — buildConfig 가 요청마다 싣는다.
    static Map<String, String> clientHeaders(LlmConfig config) {
        return CustomHeaders.apply(new LinkedHashMap<>(), config);
    }

    private static SdkClient open(String jsonKeyFile, Map<String, String> headers) {
        try {
            try (FileInputStream fis = new FileInputStream(jsonKeyFile)) {
                ServiceAccountCredentials baseCredentials = (ServiceAccountCredentials) ServiceAccountCredentials.fromStream(fis);
                String projectId = baseCredentials.getProjectId();

                GoogleCredentials credentials = baseCredentials
                    .createScoped(List.of("https://www.googleapis.com/auth/cloud-platform"));

                log.debug("Google Gen AI SDK initialized (Project: {}, Scopes: cloud-platform, Location: auto-detect)", projectId);
                return build(credentials, projectId, headers);
            }
        } catch (Exception e) {
            // 원인(파일 읽기 예외는 경로를 단다)과 경로는 서버 로그에만 남긴다 — 던지는 예외는 연결 시험 응답까지 가므로 둘 다 싣지 않는다.
            log.warn("Vertex AI SDK client 초기화 실패 (key 파일: {})", jsonKeyFile, e);
            throw new RuntimeException("Failed to initialize Vertex AI SDK client with the configured service-account key file.");
        }
    }

    static SdkClient openWithApplicationDefault(ApplicationDefaultCredentials.Source source, String project,
            Map<String, String> headers) {
        GoogleCredentials credentials = ApplicationDefaultCredentials.load(source, project,
                "https://www.googleapis.com/auth/cloud-platform");
        log.debug("Google Gen AI SDK initialized with application default credentials (Project: {})", project);
        return build(credentials, project, headers);
    }

    private static SdkClient build(GoogleCredentials credentials, String projectId, Map<String, String> headers) {
        Client.Builder builder = Client.builder()
            .project(projectId)
            .vertexAI(true)
            .credentials(credentials);
        // header 가 없을 때 httpOptions 를 아예 넘기지 않아 SDK 기본값을 그대로 둔다
        if (!headers.isEmpty()) {
            builder.httpOptions(HttpOptions.builder().headers(headers).build());
        }
        return new SdkClient(builder.build(), projectId);
    }

    CompletableFuture<LlmResponse> callStructured(LlmRequest request) {
        return LlmAsync.supplyAsync(() -> {
            LlmAbortScope.Binding inFlight = LlmAbortScope.enterCurrent();
            try {
                LlmAbortScope.checkAborted(PROVIDER, null);
                SdkClient sdk = sdk();
                boolean transcription = GeminiTranscription.applies(llmConfig, request);
                List<Content> contents = convertMessages(
                        transcription ? GeminiTranscription.messages(request) : request.getMessages());

                GenerateContentConfig config = transcription ? transcriptionConfig(request) : buildConfig(request);

                log.debug("Gemini structured call via SDK - Project: {}, Model: {}, Messages: {}, Tools: {}",
                    sdk.projectId(), llmConfig.getModelName(), contents.size(),
                    request.hasTools() ? request.getTools().size() : 0);

                if (log.isDebugEnabled()) {
                    if (request.getSystemPrompt() != null && !request.getSystemPrompt().isBlank()) {
                        log.debug("Gemini structured systemPrompt length: {}", bodyLength(request.getSystemPrompt()));
                    }
                    for (LlmMessage msg : request.getMessages()) {
                        log.debug("Gemini structured message [role={}] length: {}", msg.getRole(), bodyLength(msg.getContent()));
                    }
                }

                GenerateContentResponse response;
                try (LlmCallGate.Permit ignored = transport.callGate().enter()) {
                    response = sdk.client().models.generateContent(llmConfig.getModelName(), contents, config);
                }

                return transcription ? responseParser.parseTranscription(response.toJson())
                        : responseParser.parseSdkResponse(response);

            } catch (LlmException e) {
                throw e;
            } catch (Exception e) {
                LlmAbortScope.checkAborted(PROVIDER, e);
                throw failureOf("structured call", "Gemini 응답 처리 실패: ", e);
            } finally {
                inFlight.close();
            }
        });
    }

    CompletableFuture<LlmResponse> callStructuredStream(LlmRequest request, Consumer<StreamChunk> onChunk, ObjectMapper objectMapper) {
        return LlmAsync.supplyAsync(() -> {
            LlmAbortScope.Binding inFlight = LlmAbortScope.enterCurrent();
            try {
                LlmAbortScope.checkAborted(PROVIDER, null);
                SdkClient sdk = sdk();
                List<Content> contents = convertMessages(request.getMessages());

                GenerateContentConfig config = buildConfig(request);

                log.debug("Gemini structured stream call via SDK - Model: {}, Messages: {}",
                        llmConfig.getModelName(), contents.size());

                GeminiStreamAccumulator acc = new GeminiStreamAccumulator(objectMapper, onChunk,
                        GeminiStreamAccumulator.RawContentFormat.SDK_CONTENT);
                try (LlmCallGate.Permit ignored = transport.callGate().enter();
                     ResponseStream<GenerateContentResponse> stream =
                        sdk.client().models.generateContentStream(llmConfig.getModelName(), contents, config)) {
                    for (GenerateContentResponse chunk : stream) {
                        // chunk 경계 취소 확인 — SDK 는 java.net.http 와 달리 스레드 인터럽트로 끊긴다는
                        // 보장이 없다. 여기서 빠져나가면 try-with-resources 가 stream 을 닫아 교환이 끝난다.
                        LlmAbortScope.checkAborted(PROVIDER, null);
                        String json = chunk.toJson();
                        acc.feedHttpFrame(json);
                    }
                }

                return acc.finish();

            } catch (LlmException e) {
                throw e;
            } catch (Exception e) {
                LlmAbortScope.checkAborted(PROVIDER, e);
                throw failureOf("structured stream call", "Gemini 스트림 호출 실패: ", e);
            } finally {
                inFlight.close();
            }
        });
    }

    // SDK 의 응답 JSON 은 HTTP 경로의 generateContent 응답과 같은 꼴이다 — 검색 백엔드가 HTTP 응답과 같은 parser 로 읽는다.
    String googleSearch(String model, String query, int maxTokens) {
        LlmAbortScope.Binding inFlight = LlmAbortScope.enterCurrent();
        try {
            LlmAbortScope.checkAborted(PROVIDER, null);
            SdkClient sdk = sdk();
            GenerateContentConfig.Builder config = GenerateContentConfig.builder()
                    .tools(Tool.builder().googleSearch(GoogleSearch.builder().build()).build());
            if (maxTokens > 0) {
                config.maxOutputTokens(maxTokens);
            }
            try (LlmCallGate.Permit ignored = transport.callGate().enter()) {
                return sdk.client().models.generateContent(model, query, config.build()).toJson();
            }
        } catch (LlmException e) {
            throw e;
        } catch (Exception e) {
            LlmAbortScope.checkAborted(PROVIDER, e);
            throw failureOf("google search call", "Gemini 웹 검색 실패: ", e);
        } finally {
            inFlight.close();
        }
    }

    // 이 SDK 버전의 GenerateContentConfig 에는 audioTranscriptionConfig 자리가 없다 — extraBody 는 요청 본문에 합쳐진다.
    static GenerateContentConfig transcriptionConfig(LlmRequest request) {
        return GenerateContentConfig.builder()
                .httpOptions(HttpOptions.builder()
                        .extraBody(Map.of("generationConfig", GeminiTranscription.generationConfig(request))).build())
                .build();
    }

    GenerateContentConfig buildConfig(LlmRequest request) {
        GenerateContentConfig.Builder configBuilder = GenerateContentConfig.builder()
            .temperature((float) llmConfig.getTemperature());
        Integer maxOutputTokens = request.effectiveMaxTokens(llmConfig);
        if (maxOutputTokens != null) {
            configBuilder.maxOutputTokens(maxOutputTokens);
        }
        if (llmConfig.getTopP() != null) {
            configBuilder.topP(llmConfig.getTopP().floatValue());
        }
        if (llmConfig.getTopK() != null) {
            configBuilder.topK(llmConfig.getTopK().floatValue());
        }

        // SDK 가 요청의 header 를 client header 위에 얹는다
        Map<String, String> cacheKeyHeaders = CustomHeaders.applyCacheKey(new LinkedHashMap<>(), llmConfig,
                request.getCacheKey());
        if (!cacheKeyHeaders.isEmpty()) {
            configBuilder.httpOptions(HttpOptions.builder().headers(cacheKeyHeaders).build());
        }

        if (request.getSystemPrompt() != null && !request.getSystemPrompt().isBlank()) {
            configBuilder.systemInstruction(
                Content.fromParts(Part.fromText(request.getSystemPrompt())));
        }

        ThinkingConfig thinkingConfig = GeminiThinkingConfig.buildSdkThinkingConfig(llmConfig);
        configBuilder.thinkingConfig(thinkingConfig);

        if (request.hasResponseFormat()) {
            configBuilder.responseMimeType("application/json");
            configBuilder.responseJsonSchema(request.getResponseFormat().getSchema());
        }

        if (request.hasTools()) {
            configBuilder.tools(convertTools(request.getTools()));

            ToolConfig toolConfig = buildSdkToolConfig(request.getToolChoice());
            if (toolConfig != null) {
                configBuilder.toolConfig(toolConfig);
            }
        }

        return configBuilder.build();
    }

    static List<Content> convertMessages(List<LlmMessage> messages) {
        List<Content> contents = new ArrayList<>();
        // 연속된 tool 메시지를 하나의 Content로 합치기 위한 버퍼
        List<Part> pendingToolParts = new ArrayList<>();
        GeminiCallIds callIds = new GeminiCallIds();

        for (LlmMessage msg : messages) {
            if ("tool".equals(msg.getRole())) {
                // tool 메시지는 버퍼에 모아둠
                Map<String, Object> responseMap = new HashMap<>();
                responseMap.put("result", msg.getContent());
                FunctionResponse.Builder response = FunctionResponse.builder()
                        .name(callIds.nameFor(msg.getToolCallId()))
                        .response(responseMap);
                String wireId = callIds.wireIdFor(msg.getToolCallId());
                if (wireId != null) {
                    response.id(wireId);
                }
                pendingToolParts.add(Part.builder().functionResponse(response.build()).build());
            } else {
                // tool이 아닌 메시지가 오면 버퍼에 쌓인 tool 응답을 하나의 Content로 flush
                if (!pendingToolParts.isEmpty()) {
                    contents.add(Content.builder()
                        .role("user")
                        .parts(new ArrayList<>(pendingToolParts))
                        .build());
                    pendingToolParts.clear();
                }

                if ("user".equals(msg.getRole())) {
                    List<Part> userParts;
                    if (msg.hasMultimodalParts()) {
                        userParts = toSdkParts(msg.getParts());
                    } else {
                        userParts = List.of(Part.fromText(msg.getContent()));
                    }
                    contents.add(Content.builder()
                        .role("user")
                        .parts(userParts)
                        .build());
                } else if (GeminiHistory.isModelTurn(msg)) {
                    callIds.register(msg.getToolCalls());
                    // 원본 Content가 보존되어 있으면 그대로 사용 (thought signature 등 provider 메타데이터 보존)
                    Content rawContent = rawContent(msg.getRawProviderContent());
                    if (rawContent != null) {
                        contents.add(rawContent);
                    } else {
                        List<Part> parts = new ArrayList<>();
                        for (GeminiHistory.ModelPart part : GeminiHistory.modelParts(msg)) {
                            if (part instanceof GeminiHistory.Thought thought) {
                                parts.add(thoughtPart(thought));
                            } else if (part instanceof GeminiHistory.Text text) {
                                parts.add(Part.fromText(text.text()));
                            } else if (part instanceof GeminiHistory.Call call) {
                                FunctionCall.Builder fn = FunctionCall.builder()
                                        .name(call.call().getName())
                                        .args(call.call().getArguments());
                                if (call.wireId() != null) {
                                    fn.id(call.wireId());
                                }
                                parts.add(Part.builder().functionCall(fn.build()).build());
                            }
                        }
                        // 빈 parts 방지: thinking-only 응답 등으로 content와 toolCalls 모두 없을 때 skip
                        if (!parts.isEmpty()) {
                            contents.add(Content.builder()
                                .role("model")
                                .parts(parts)
                                .build());
                        }
                    }
                }
            }
        }

        // 마지막에 남은 tool 응답 flush
        if (!pendingToolParts.isEmpty()) {
            contents.add(Content.builder()
                .role("user")
                .parts(new ArrayList<>(pendingToolParts))
                .build());
        }

        return contents;
    }

    /**
     * Gemini API 는 사고 조각에 서명을 요구한다. 서명이 없거나 읽히지 않으면 400 을 피하려고 글 조각으로 낮춘다.
     */
    private static Part thoughtPart(GeminiHistory.Thought thought) {
        if (thought.signature() == null || thought.signature().isBlank()) {
            log.warn("Thinking content present but signature missing. Fallback to text to avoid API error.");
            return Part.fromText(thought.text());
        }
        try {
            return Part.builder().text(thought.text()).thought(true)
                    .thoughtSignature(Base64.getDecoder().decode(thought.signature())).build();
        } catch (IllegalArgumentException e) {
            log.warn("Failed to decode thinking signature: {}. Fallback to text.", e.getMessage());
            return Part.fromText(thought.text());
        }
    }

    private static List<Part> toSdkParts(List<LlmContent> contentParts) {
        List<Part> parts = new ArrayList<>();
        for (LlmContent part : contentParts) {
            if (part instanceof TextPart tp) {
                parts.add(Part.fromText(tp.getText()));
            } else if (part instanceof ImagePart ip) {
                parts.add(Part.fromBytes(ip.getData(), ip.getMediaType()));
            } else if (part instanceof AudioPart ap) {
                // HTTP 경로의 inlineData 와 같은 자리 — JSON key file 배포도 받아쓰기가 돼야 한다
                parts.add(Part.fromBytes(ap.getData(), ap.getMediaType()));
            } else {
                throw new ImagesUnsupportedException("gemini",
                        "unknown content part type: " + part.getClass().getName());
            }
        }
        return parts;
    }

    private List<Tool> convertTools(List<ToolDefinition> toolDefs) {
        List<FunctionDeclaration> funcDecls = new ArrayList<>();
        for (ToolDefinition toolDef : toolDefs) {
            FunctionDeclaration.Builder fdBuilder = FunctionDeclaration.builder()
                .name(toolDef.getName())
                .description(toolDef.getDescription() != null ? toolDef.getDescription() : "");

            if (toolDef.getParameters() != null) {
                fdBuilder.parametersJsonSchema(toolDef.getParameters());
            }

            funcDecls.add(fdBuilder.build());
        }
        return List.of(Tool.builder()
            .functionDeclarations(funcDecls)
            .build());
    }

    /**
     * {@link ToolChoice} → Gemini SDK {@link ToolConfig} 변환.
     * {@code Specific} 케이스는 mode=ANY + allowedFunctionNames=[name] 로 매핑.
     * null/Auto 둘 다 null 반환 (SDK 측 기본값에 위임).
     */
    private ToolConfig buildSdkToolConfig(ToolChoice choice) {
        if (choice == null || choice instanceof ToolChoice.Auto) {
            return null;
        }
        FunctionCallingConfigMode.Known mode;
        List<String> allowedNames = null;
        if (choice instanceof ToolChoice.Required) {
            mode = FunctionCallingConfigMode.Known.ANY;
        } else if (choice instanceof ToolChoice.None) {
            mode = FunctionCallingConfigMode.Known.NONE;
        } else if (choice instanceof ToolChoice.Specific s) {
            mode = FunctionCallingConfigMode.Known.ANY;
            allowedNames = List.of(s.name());
        } else {
            throw new IllegalStateException("Unknown ToolChoice subtype: " + choice.getClass());
        }
        FunctionCallingConfig.Builder fccBuilder = FunctionCallingConfig.builder()
                .mode(new FunctionCallingConfigMode(mode));
        if (allowedNames != null) {
            fccBuilder.allowedFunctionNames(allowedNames);
        }
        return ToolConfig.builder()
                .functionCallingConfig(fccBuilder.build())
                .build();
    }

    /** 저장된 대화에서 온 원본은 REST 모양 Map 이다 — 같은 모양이라 SDK Content 로 다시 읽는다. 읽지 못하면 null. */
    static Content rawContent(Object raw) {
        if (raw instanceof Content content) {
            return content;
        }
        if (raw instanceof Map<?, ?> map) {
            try {
                return Content.fromJson(JsonMappers.DEFAULT.writeValueAsString(map));
            } catch (Exception e) {
                log.debug("저장된 gemini content 를 SDK 모양으로 읽지 못해 글·호출로 보낸다: {}", e.toString());
            }
        }
        return null;
    }

    /**
     * 분류된 실패({@link LlmException} — 429·5xx·연결·컨텍스트 초과)는 재시도·압축이 맡는 정상 경로라 ERROR 로 남기지 않는다. 그 호출을 잡는
     * 쪽이 재시도·trace 로 남긴다. 분류되지 않은 실패만 스택과 함께 ERROR 다.
     */
    static RuntimeException failureOf(String call, String failurePrefix, Exception e) {
        RuntimeException domain = toDomainException(failurePrefix, e);
        if (domain instanceof LlmException) {
            log.debug("Gemini SDK {} failed: {}", call, extractRootCauseMessage(e));
        } else {
            log.error("Gemini SDK {} failed: {}", call, extractRootCauseMessage(e), e);
        }
        return domain;
    }

    /**
     * SDK 예외는 {@link LlmException} 계층 밖에서 온다 — 이 경로는 {@code LlmHttpClient} 를 지나지
     * 않으므로 status → 예외 타입 번역이 여기서 한 번 더 필요하다. 번역이 빠지면 <b>이 경로만</b>
     * 상위 복구가 발동하지 않는다: 429 는 재시도 없이, 컨텍스트 초과는 압축 없이 provider 원문이
     * 그대로 사용자 답변이 된다.
     */
    private static RuntimeException toDomainException(String failurePrefix, Exception e) {
        // 호출 상한 대기 중 인터럽트(취소가 건 것은 호출한 쪽이 먼저 걸러 낸다) — HTTP 경로처럼 플래그를 되살리고, 기다려서 낫는
        // 실패가 아니므로 오류 키 없는 실패로 보고한다.
        if (e instanceof InterruptedException) {
            Thread.currentThread().interrupt();
            return new RuntimeException("Gemini SDK call interrupted", e);
        }
        String rootCause = extractRootCauseMessage(e);
        ApiException api = apiExceptionIn(e);
        if (api != null) {
            return LlmErrorTaxonomy.fromStatus(failurePrefix + rootCause, PROVIDER, api.code(), api.message(), e);
        }
        // SDK 가 status 를 안 실어주는 실패(전송 계층 등) — 문구로만 초과를 가려낸다.
        if (ContextOverflowException.indicatesOverflow(e)) {
            return new ContextOverflowException("Context overflow: " + rootCause, PROVIDER, e);
        }
        LlmException transport = LlmErrorTaxonomy.fromTransport(failurePrefix + rootCause, PROVIDER, e);
        if (transport != null) {
            return transport;
        }
        return new RuntimeException(failurePrefix + rootCause, e);
    }

    private static ApiException apiExceptionIn(Throwable t) {
        for (Throwable c = t; c != null; c = (c.getCause() == c ? null : c.getCause())) {
            if (c instanceof ApiException api) {
                return api;
            }
        }
        return null;
    }

    private static String extractRootCauseMessage(Throwable t) {
        Throwable cause = t;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause.getMessage() != null ? cause.getMessage() : cause.getClass().getSimpleName();
    }
}
