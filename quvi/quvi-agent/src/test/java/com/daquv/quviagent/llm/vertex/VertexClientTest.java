package com.daquv.quviagent.llm.vertex;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Collections;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.common.LlmHttpTransport;

/**
 * Purpose: refactor-safety — Vertex OpenAI-compat URL 결정(modelType 별)의 input→output 회귀 신호.
 * 두 modelType 이 VertexClient 를 공유한다: {@code vertex}(managed=endpoints/openapi 조립) /
 * {@code vertex-endpoint}(self-deployed=url 그대로). 실제 Vertex 호출 없이는 잡히지 않는 경로라
 * 순수 조립 함수 + modelType 분기 + 설정 검증/빌더 배선만 잠근다 (mock 미사용).
 *
 * Rule: LLM-A1, LLM-A2, LLM-A3, LLM-C1
 */
public class VertexClientTest {

    private static final LlmHttpTransport TX = new LlmHttpTransport();

    /** modelType=vertex (managed) 설정. LlmClient eager 생성 시 GeminiClient SA 검증 우회 위해 직접 생성. */
    private LlmConfig managedConfig(String vertexLocation, String jsonKeyFile) {
        return managedConfig(vertexLocation, jsonKeyFile, "", Collections.emptyMap());
    }

    private LlmConfig managedConfig(String vertexLocation, String jsonKeyFile, String apiKey,
                                    Map<String, String> customHeaders) {
        return LlmConfig.builder()
                .url("").modelName("google/gemini-2.5-flash").modelType("vertex").temperature(0.1).maxTokens(1000)
                .thinkingBudget(0).verbosity("").effortLevel("").apiKey(apiKey).jsonKeyFile(jsonKeyFile)
                .customHeaders(customHeaders).streamingDefault(false)
                .parallelToolCalls(null).vertexLocation(vertexLocation)
                .build();
    }

    /** SA key file 없이 고정 project·token 을 내는 credentials. */
    private static VertexCredentialsProvider fixedCredentials(String project, String token) {
        return new VertexCredentialsProvider(null) {
            @Override
            public String projectId() {
                return project;
            }

            @Override
            public String accessToken() {
                return token;
            }
        };
    }

    /** modelType=vertex-endpoint (self-deployed) 설정. */
    private LlmConfig endpointConfig(String url, String jsonKeyFile) {
        return LlmConfig.builder()
                .url(url).modelName("google/gemma-4-E4B-it").modelType("vertex-endpoint").temperature(0.1).maxTokens(1000)
                .thinkingBudget(0).verbosity("").effortLevel("").apiKey("").jsonKeyFile(jsonKeyFile)
                .customHeaders(Collections.emptyMap()).streamingDefault(false)
                .parallelToolCalls(null).vertexLocation("")
                .build();
    }

    // ---- managed: endpoints/openapi 조립 ----

    @Test
    public void shouldBuildOpenapiUrlForRegion() {
        assertThat(VertexClient.buildOpenapiUrl("us-central1", "my-proj"))
                .isEqualTo("https://us-central1-aiplatform.googleapis.com/v1/projects/my-proj"
                        + "/locations/us-central1/endpoints/openapi/chat/completions");
    }

    @Test
    public void shouldBuildOpenapiUrlForGlobalWithoutRegionPrefix() {
        // global 은 host 에 리전 prefix 를 붙이지 않는다
        assertThat(VertexClient.buildOpenapiUrl("global", "my-proj"))
                .isEqualTo("https://aiplatform.googleapis.com/v1/projects/my-proj"
                        + "/locations/global/endpoints/openapi/chat/completions");
    }

    @Test
    public void shouldThrowWhenManagedLocationMissing() {
        VertexClient client = new VertexClient(managedConfig("", ""), TX);
        assertThatThrownBy(client::buildRequestUrl)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("vertexLocation");
    }

    @Test
    public void shouldThrowWhenManagedJsonKeyFileMissing() {
        // location 은 있으나 SA json 미설정 → credentials 로드 단계에서 실패
        VertexClient client = new VertexClient(managedConfig("us-central1", ""), TX);
        assertThatThrownBy(client::buildRequestUrl)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("jsonKeyFile");
    }

    @Test
    public void shouldAssembleManagedUrlFromServiceAccountProject() {
        VertexClient client = new VertexClient(managedConfig("us-central1", ""), TX,
                fixedCredentials("sa-proj", "sa-token"));
        assertThat(client.buildRequestUrl())
                .isEqualTo("https://us-central1-aiplatform.googleapis.com/v1/projects/sa-proj"
                        + "/locations/us-central1/endpoints/openapi/chat/completions");
    }

    @Test
    public void shouldSendServiceAccountTokenOverOperatorAuthorizationHeader() {
        // Vertex 는 SA token 만 받는다 — apiKey 나 운영자 header 가 Authorization 을 적어도 SA token 하나만 나간다
        VertexClient client = new VertexClient(
                managedConfig("us-central1", "", "operator-key",
                        Map.of("authorization", "Bearer operator-header", "X-Trace", "t1")),
                TX, fixedCredentials("sa-proj", "sa-token"));

        Map<String, String> headers = client.buildHeaders(false);

        assertThat(headers).containsEntry("Authorization", "Bearer sa-token")
                .containsEntry("X-Trace", "t1");
        assertThat(headers.keySet()).filteredOn(name -> name.equalsIgnoreCase("Authorization")).hasSize(1);
    }

    // ---- vertex-endpoint: url 그대로 ----

    @Test
    public void shouldUseUrlAsBaseForEndpoint() {
        // self-deployed dedicated endpoint: url 그대로 + /chat/completions 부착 (조립·location 무관)
        String dedicated = "https://mg-endpoint-9a595ea9.us-central1-460859802854.prediction.vertexai.goog"
                + "/v1beta1/projects/p/locations/us-central1/endpoints/mg-endpoint-9a595ea9";
        VertexClient client = new VertexClient(endpointConfig(dedicated, ""), TX);
        assertThat(client.buildRequestUrl()).isEqualTo(dedicated + "/chat/completions");
    }

    @Test
    public void shouldNotDoubleAppendChatCompletions() {
        String dedicated = "https://host.prediction.vertexai.goog/v1beta1/projects/p/locations/us-central1/"
                + "endpoints/e/chat/completions";
        VertexClient client = new VertexClient(endpointConfig(dedicated, ""), TX);
        assertThat(client.buildRequestUrl()).isEqualTo(dedicated);
    }

    @Test
    public void shouldStripEveryTrailingSlashOfEndpointUrl() {
        String base = "https://host.prediction.vertexai.goog/v1beta1/projects/p/locations/us-central1/endpoints/e";
        VertexClient client = new VertexClient(endpointConfig(base + "//", ""), TX);
        assertThat(client.buildRequestUrl()).isEqualTo(base + "/chat/completions");
    }

    @Test
    public void shouldThrowWhenEndpointUrlMissing() {
        VertexClient client = new VertexClient(endpointConfig("", ""), TX);
        assertThatThrownBy(client::buildRequestUrl)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("url");
    }
}
