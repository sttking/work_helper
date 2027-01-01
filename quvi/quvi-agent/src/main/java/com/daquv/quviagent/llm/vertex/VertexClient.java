package com.daquv.quviagent.llm.vertex;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import lombok.extern.slf4j.Slf4j;

import com.daquv.quviagent.llm.auth.ApplicationDefaultCredentials;
import com.daquv.quviagent.llm.common.CustomHeaders;
import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llm.common.ModelInfo;
import com.daquv.quviagent.llm.common.OpenAiUrlNormalizer;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.vllm.VllmClient;

/**
 * Vertex AI OpenAI-compatible Chat Completions client.
 *
 * <p>Vertex AI 는 native Gemini API({@code generateContent}) 외에 OpenAI Chat Completions 와이어 포맷을
 * 그대로 받는 호환 엔드포인트를 제공한다. 동일 엔드포인트로 (a) Gemini, (b) Model Garden MaaS open 모델,
 * (c) self-deploy 한 endpoint 모델을 모두 호출할 수 있다.</p>
 *
 * <p>와이어가 OpenAI 호환이므로 {@link VllmClient} 를 상속해 request/response 빌더·파서를 재사용하고,
 * Vertex 고유의 차이(엔드포인트 URL, OAuth2 Bearer 인증)만 {@link #buildRequestUrl()} /
 * {@link #buildHeaders(boolean)} 오버라이드로 처리한다. 요청 바디는 순수 OpenAI 포맷이라 래핑하지 않는다.</p>
 *
 * <p><b>주의</b>: 이 경로는 OpenAI 스키마라 Gemini native 기능(thinking config 등)은 노출되지 않는다. Gemini 를
 * 풀 기능으로 쓰려면 {@code modelType=gemini} 를 사용한다. thought signature 는 예외로 {@code tool_calls[].extra_content}
 * 에 실려 오고, 받은 그대로 다음 요청에 되돌려야 Gemini 3 의 tool loop 둘째 step 이 400 이 나지 않는다.</p>
 *
 * <p><b>두 modelType 이 이 클라이언트를 공유</b>한다 — 와이어·인증은 동일하고 endpoint 주소 결정만 다르다:</p>
 * <ul>
 *   <li><b>{@code vertex}</b> (managed: Gemini + MaaS open 모델): {@code url} 은 무시하고 {@code vertexLocation}
 *       + SA project 로 {@code .../v1/.../endpoints/openapi/chat/completions} 를 조립. Gemini·MaaS 가 동일 설정(모델명만 차이).</li>
 *   <li><b>{@code vertex-endpoint}</b> (self-deployed dedicated endpoint): {@code url} 에 endpoint base URL
 *       (예: {@code https://mg-endpoint-xxx....prediction.vertexai.goog/v1beta1/projects/.../endpoints/{id}})
 *       를 넣으면 그대로 사용하고 {@code /chat/completions} 만 부착. dedicated DNS 는 조립 불가하므로 명시 필수.</li>
 * </ul>
 *
 * <p>설정 매핑:</p>
 * <ul>
 *   <li>{@code modelType} → {@code vertex}(managed) 또는 {@code vertex-endpoint}(self-deployed) — 이게 URL 모드를 결정</li>
 *   <li>{@code modelName} → OpenAI {@code model} 필드 (예: {@code google/gemini-2.5-flash},
 *       {@code openai/gpt-oss-120b-maas}, self-deployed 는 배포명)</li>
 *   <li>{@code vertexLocation} → ({@code vertex} 한정) managed 리전 (예: {@code us-central1}, {@code global})</li>
 *   <li>{@code url} → ({@code vertex-endpoint} 한정) self-deployed endpoint base URL</li>
 *   <li>{@code jsonKeyFile} → Service Account (Bearer 토큰; {@code vertex} 에선 project ID 도출에도 사용)</li>
 *   <li>{@code applicationDefaultCredentials} + {@code googleCloudProject} → key file 대신 서버 계정(ADC)</li>
 * </ul>
 */
@Slf4j
public class VertexClient extends VllmClient {

    private static final String CHAT_COMPLETIONS_SUFFIX = "/chat/completions";

    private final LlmHttpTransport transport;
    private volatile VertexCredentialsProvider credentialsProvider;

    public VertexClient(LlmConfig llmConfig, LlmHttpTransport transport) {
        this(llmConfig, transport, null);
    }

    /** {@code credentialsProvider} 가 null 이면 첫 호출 때 transport 의 key file 공유 자리에서 꺼낸다. */
    VertexClient(LlmConfig llmConfig, LlmHttpTransport transport, VertexCredentialsProvider credentialsProvider) {
        super(llmConfig, transport, skipsTlsVerification(llmConfig, insecureTlsEnabled()),
                List.of(OpenAiUrlNormalizer::ensureChatCompletions));
        this.transport = transport;
        this.credentialsProvider = credentialsProvider;
    }

    static boolean skipsTlsVerification(LlmConfig llmConfig, boolean insecureFlag) {
        // managed vertex 는 Google 공인 CA 주소라 flag 와 무관하게 검증한다 — skip 은 내부망 endpoint 만.
        return insecureFlag && isEndpoint(llmConfig);
    }

    private static boolean isEndpoint(LlmConfig llmConfig) {
        return llmConfig != null && MODEL_TYPE_ENDPOINT.equalsIgnoreCase(llmConfig.getModelType());
    }

    /**
     * lazy resolve. {@link com.daquv.quviagent.llm.LlmClient} 는 modelType 과 무관하게 모든 client 를 즉시 생성하므로
     * vertex 가 아닌 설정에서 생성자가 실패하지 않도록 첫 호출 시점에 초기화한다.
     */
    private VertexCredentialsProvider credentials() {
        VertexCredentialsProvider p = credentialsProvider;
        if (p == null) {
            // client 는 node 마다 새로 만들어진다 — 공유 자리에서 꺼내야 1시간짜리 token 을 node 마다 다시 받지 않는다.
            if (llmConfig.getAuthType() == LlmConfig.AuthType.ADC) {
                // key file 이 없어 project 가 자리를 가른다 — project 가 다른 두 항목이 한 token 공급자를 나눠 쓰면 안 된다.
                String project = llmConfig.getGoogleCloudProject();
                p = transport.keyFileScoped(List.of(VertexCredentialsProvider.class, project), "",
                        () -> VertexCredentialsProvider.applicationDefault(ApplicationDefaultCredentials.GOOGLE_DEFAULT,
                                project));
            } else {
                String keyFile = llmConfig.getJsonKeyFile();
                p = transport.keyFileScoped(VertexCredentialsProvider.class, keyFile,
                        () -> new VertexCredentialsProvider(keyFile));
            }
            credentialsProvider = p;
        }
        return p;
    }

    /** self-deployed dedicated endpoint 를 가리키는 modelType. 이 값이면 {@code url} 을 그대로 사용한다. */
    public static final String MODEL_TYPE_ENDPOINT = "vertex-endpoint";

    /**
     * managed vertex 에는 vLLM 의 {@code /v1/models} 가 없음 — VllmClient 상속 누수 방지 명시 override.
     * vertex-endpoint(self-deployed vLLM)도 프로브하지 않고 수동 입력으로 운영.
     */
    @Override
    public Optional<Integer> fetchContextWindow() {
        return Optional.empty();
    }

    /** {@link #fetchContextWindow()} 와 동일 — VllmClient 상속 누수 방지 명시 override. */
    @Override
    public boolean supportsContextWindowFetch() {
        return false;
    }

    /** managed vertex 에는 vLLM 의 {@code /tokenize} 가 없음 — VllmClient 상속 누수 방지 명시 override. */
    @Override
    public boolean supportsTokenCount() {
        return false;
    }

    /** {@link #supportsTokenCount()} 와 동일 — VllmClient 구현이 상속되어 엉뚱한 URL 을 치지 않게 막는다. */
    @Override
    public int countInputTokens(LlmRequest request) {
        throw new UnsupportedOperationException(
                "Vertex AI 는 토큰 세기를 지원하지 않습니다 (modelType=" + llmConfig.getModelType() + ")");
    }

    /**
     * managed vertex 의 openapi 엔드포인트에는 {@code /v1/models} 목록이 없고, vertex-endpoint 는
     * dedicated DNS 라 base 조립이 불가능하다 — 연결 테스트는 목록 probe 대신 실제 호출 1회로 fallback.
     * VllmClient 상속 누수 방지 명시 override.
     */
    @Override
    public boolean supportsModelListing() {
        return false;
    }

    /** {@link #supportsModelListing()} 과 동일 — VllmClient 구현이 상속되어 엉뚱한 URL 을 치지 않게 막는다. */
    @Override
    public List<ModelInfo> fetchModels(Duration timeout) {
        throw new UnsupportedOperationException(
                "Vertex AI 는 모델 목록 조회를 지원하지 않습니다 (modelType=" + llmConfig.getModelType() + ")");
    }

    @Override
    protected String buildRequestUrl() {
        // self-deployed (modelType=vertex-endpoint): operator 가 /llm 의 url 에 dedicated endpoint base URL 을 넣는다.
        // dedicated endpoint DNS (예: mg-endpoint-...prediction.vertexai.goog/v1beta1/.../endpoints/{id}) 는
        // project number·DNS 라벨이 박혀 있어 조립이 불가능하므로, url 을 그대로 받아 /chat/completions 만 부착한다.
        if (MODEL_TYPE_ENDPOINT.equalsIgnoreCase(llmConfig.getModelType())) {
            String url = llmConfig.getUrl();
            if (url == null || url.isBlank()) {
                throw new IllegalStateException(
                        "Vertex AI(modelType=vertex-endpoint) 는 url(self-deployed endpoint base URL) 설정이 필요합니다");
            }
            String requestUrl = OpenAiUrlNormalizer.ensureChatCompletions(url);
            log.debug("Vertex AI request URL (endpoint): {}", requestUrl);
            return requestUrl;
        }

        // managed (modelType=vertex): Gemini + MaaS open 모델 — endpoints/openapi 를 location 으로 조립 (url 무시)
        String location = llmConfig.getVertexLocation();
        if (location == null || location.isEmpty()) {
            throw new IllegalStateException(
                    "Vertex AI(modelType=vertex) 는 vertexLocation 설정이 필요합니다 (예: us-central1, global)");
        }
        String project = credentials().projectId();
        String requestUrl = buildOpenapiUrl(location, project);
        log.debug("Vertex AI request URL (openapi): {}", requestUrl);
        return requestUrl;
    }

    /**
     * managed Vertex({@code endpoints/openapi}) chat/completions URL 조립 (순수 함수 — credentials 불필요).
     * Gemini · MaaS open 모델 공용. {@code location=global} 이면 호스트에 리전 prefix 를 붙이지 않는다.
     *
     * @param location {@code us-central1} 등 리전, 또는 {@code global}
     */
    static String buildOpenapiUrl(String location, String project) {
        String host = "global".equalsIgnoreCase(location)
                ? "aiplatform.googleapis.com"
                : location + "-aiplatform.googleapis.com";
        return String.format(
                "https://%s/v1/projects/%s/locations/%s/endpoints/openapi%s",
                host, project, location, CHAT_COMPLETIONS_SUFFIX);
    }

    @Override
    protected Map<String, String> buildHeaders(boolean streaming) {
        // VllmClient 가 Content-Type/Accept/User-Agent + customHeaders 를 채운 뒤 Vertex Bearer 토큰만 부착.
        // 운영자 header 보다 나중이라 Authorization 은 SA token 이 이긴다 — Vertex 는 그 token 만 받는다.
        Map<String, String> headers = super.buildHeaders(streaming);
        CustomHeaders.put(headers, "Authorization", "Bearer " + credentials().accessToken());
        return headers;
    }
}
