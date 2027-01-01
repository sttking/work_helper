package com.daquv.quviagent.llm.config;

import com.daquv.quviagent.llm.auth.AwsSigV4Credential;
import com.daquv.quviagent.llm.auth.EntraIdCredential;
import com.daquv.quviagent.llm.config.LlmCredentialsLoader.LlmCredentials;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 등록한 공급자의 자격 항목을 읽는 정책:
 *          (1) modelType → 항목 매핑 (`gpt` → `openai`, `vertex-endpoint` → `vertex`),
 *          (2) 항목 모양 분기 (`api_key` vs `json_key_file` — Gemini·Vertex 만 file path),
 *          (3) 항목이 없으면 null — 자격 없음이고, 인증이 필요 없는 vllm 만 그대로 선다.
 *          파일은 읽지 않는다 — 항목은 DB 에 봉인돼 있다가 열린 JSON 객체다.
 *          (CLAUDE.md `Testing > Test purpose`)
 */
public class LlmCredentialsLoaderTest {

    private static final String ENTRIES = """
            {"credentials":{
              "openai":{"type":"api_key","api_key":"sk-test-openai-key"},
              "gemini":{"type":"service_account","json_key_file":"/path/to/service-account.json"},
              "claude":{"type":"api_key","api_key":"sk-ant-test-claude-key"},
              "vllm":{"type":"none","api_key":""},
              "vertex":{"json_key_file":"/path/to/vertex-sa.json","location":"us-central1"}}}""";

    private static LlmCredentials of(String modelType) {
        return RegisteredCredentials.of(ENTRIES, modelType);
    }

    @Test
    public void testOpenaiType_ReturnsApiKey() {
        LlmCredentials result = of("gpt");

        assertThat(result.getApiKey()).isEqualTo("sk-test-openai-key");
        assertThat(result.getJsonKeyFile()).isEmpty();
        assertThat(result.getVertexLocation()).isEmpty();
    }

    @Test
    public void testGeminiServiceAccount_ReturnsJsonKeyFile() {
        LlmCredentials result = of("gemini");

        assertThat(result.getJsonKeyFile()).isEqualTo("/path/to/service-account.json");
        assertThat(result.getApiKey()).isEmpty();
    }

    @Test
    public void testVertex_ReturnsJsonKeyFileAndLocation() {
        LlmCredentials result = of("vertex");

        // SA json_key_file + (managed용) Vertex 리전을 함께 추출
        assertThat(result.getJsonKeyFile()).isEqualTo("/path/to/vertex-sa.json");
        assertThat(result.getVertexLocation()).isEqualTo("us-central1");
        assertThat(result.getApiKey()).isEmpty();
    }

    @Test
    public void testVertexEndpoint_SharesTheVertexEntryShape() {
        // vertex-endpoint 는 vertex 와 같은 모양의 항목(SA)을 받는다 — url 은 공급자의 주소에서 따로 온다
        LlmCredentials result = LlmCredentialsLoader.fromEntry(
                Map.of("json_key_file", "/path/to/vertex-sa.json", "location", "us-central1"), "vertex-endpoint");

        assertThat(result.getJsonKeyFile()).isEqualTo("/path/to/vertex-sa.json");
    }

    @Test
    public void testVllmNoneType_ReturnsEmptyCredentials() {
        LlmCredentials result = of("vllm");

        assertThat(result.getApiKey()).isEmpty();
        assertThat(result.getJsonKeyFile()).isEmpty();
    }

    @Test
    public void testNoEntry_ReturnsNull() {
        assertThat(LlmCredentialsLoader.fromEntry(null, "gpt")).isNull();
        assertThat(of("unknown_model")).isNull();
    }

    /**
     * header 는 문자열 값만 받고, body 의 null 값은 "그 필드를 빼라" 라서 버리지 않고 그대로 넘긴다.
     */
    @Test
    public void testHeadersAndBodyAdjustments() {
        LlmCredentials result = RegisteredCredentials.of("""
                {"credentials":{"vllm":{"type":"none",
                  "headers":{"X-Gateway-Key":"gw-1","X-Retries":3,"X-Empty":""},
                  "body":{"chat_template_kwargs":null,"top_k":20}}}}""", "vllm");

        assertThat(result.getHeaders()).containsExactly(Map.entry("X-Gateway-Key", "gw-1"));
        assertThat(result.getBody()).containsEntry("chat_template_kwargs", null).containsEntry("top_k", 20);
    }

    @Test
    public void testRequestCredentialTypes() {
        String entries = """
                {"credentials":{
                  "openai":{"type":"entra_id","tenant_id":"t-1","client_id":"c-1","client_secret":"s-1"},
                  "claude":{"type":"aws_sigv4","access_key_id":"AKIA1","secret_access_key":"sk-1",
                    "session_token":"st-1","region":"us-east-1"},
                  "vllm":{"type":"aws_sigv4","access_key_id":"AKIA1"},
                  "gemini":{"type":"entra_id","tenant_id":"t-1","client_id":"c-1","client_secret":"s-1"}}}""";

        assertThat(RegisteredCredentials.of(entries, "gpt").getRequestCredential()).isEqualTo(new EntraIdCredential(
                "t-1", "c-1", "s-1", EntraIdCredential.DEFAULT_SCOPE, EntraIdCredential.DEFAULT_AUTHORITY_HOST));
        assertThat(RegisteredCredentials.of(entries, "claude").getRequestCredential())
                .isEqualTo(new AwsSigV4Credential("AKIA1", "sk-1", "st-1", "us-east-1", ""));
        // 필수 값이 빠졌거나 그 provider 가 요청 인증을 얹지 못하면 자격증명이 없는 것과 같다
        assertThat(RegisteredCredentials.of(entries, "vllm").getRequestCredential()).isNull();
        assertThat(RegisteredCredentials.of(entries, "gemini").getRequestCredential()).isNull();
        assertThat(RegisteredCredentials.of(entries, "gemini").getApiKey()).isEmpty();
    }

    /** 인증 정보 객체가 통째로 로그에 실려도 키와 gateway 인증 header 값은 찍히지 않는다. */
    @Test
    public void testToString_OmitsApiKeyAndHeaderValues() {
        LlmCredentials result = RegisteredCredentials.of("""
                {"credentials":{"vllm":{"type":"api_key","api_key":"sk-secret-key",
                  "headers":{"X-Gateway-Key":"gw-secret"}}}}""", "vllm");

        assertThat(result.getApiKey()).isEqualTo("sk-secret-key");
        assertThat(result.toString()).doesNotContain("sk-secret-key").doesNotContain("gw-secret");
    }
}
