package com.daquv.quviagent.runtime.tool.websearch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.gemini.GeminiClient;
import com.google.genai.types.Candidate;
import com.google.genai.types.Content;
import com.google.genai.types.FinishReason;
import com.google.genai.types.GenerateContentResponse;
import com.google.genai.types.GroundingChunk;
import com.google.genai.types.GroundingChunkWeb;
import com.google.genai.types.GroundingMetadata;
import com.google.genai.types.Part;

/**
 * Purpose: boundary — 서비스 계정으로 인증한 Gemini 언어모델 연결에서 Gemini 공급자 검색은 빈 키·빈 주소의 HTTP 가 아니라 그 연결의
 * SDK client(그 서비스 계정, 그 서버)로 가고, SDK 가 돌려준 응답 JSON 도 HTTP 응답처럼 답·출처·잘림으로 읽힌다. 그 길의 실패는
 * 내부 오류가 아니라 실패한 검색이다.
 *
 * Rule: WS-I3
 */
class GeminiServiceAccountSearchBackendTest {

    @TempDir
    Path tempDir;

    @Test
    void sdkResponseJsonReadsLikeTheHttpResponse() throws Exception {
        String json = GenerateContentResponse.builder().candidates(Candidate.builder()
                .finishReason(new FinishReason(FinishReason.Known.MAX_TOKENS))
                .content(Content.builder().role("model").parts(Part.fromText("C is at most 0.030%.")))
                .groundingMetadata(GroundingMetadata.builder().groundingChunks(
                        GroundingChunk.builder().web(GroundingChunkWeb.builder()
                                .uri("https://redirect.example/a").title("standard.example")))))
                .build().toJson();

        String[] asked = new String[3];
        WebSearchBackend backend = new GeminiServiceAccountSearchBackend((model, query, maxTokens) -> {
            asked[0] = model;
            asked[1] = query;
            asked[2] = String.valueOf(maxTokens);
            return json;
        }, "m1", 256);

        WebSearchBackend.Result r = backend.search("STS316L composition");

        assertThat(asked).containsExactly("m1", "STS316L composition", "256");
        assertThat(r.answer()).isEqualTo("C is at most 0.030%.");
        assertThat(r.sources()).extracting(WebSearchBackend.Source::url).containsExactly("https://redirect.example/a");
        assertThat(r.sources()).extracting(WebSearchBackend.Source::title).containsExactly("standard.example");
        assertThat(r.truncated()).isTrue();
    }

    @Test
    void aServiceAccountConnectionSearchesThroughItsSdkClientAndItsFailureIsAFailedSearch() throws Exception {
        Path keyFile = Files.writeString(tempDir.resolve("sa.json"), "{\"type\":\"service_account\"}");
        LlmConfig config = LlmConfig.builder()
                .url("").modelName("gemini-x").modelType("gemini").maxTokens(128)
                .apiKey("").jsonKeyFile(keyFile.toString())
                .build();
        assertThat(config.getAuthType()).isEqualTo(LlmConfig.AuthType.SERVICE_ACCOUNT);
        GeminiClient gemini = new GeminiClient(config, new LlmHttpTransport());

        WebSearchBackend backend = new GeminiServiceAccountSearchBackend(
                gemini::googleSearchWithServiceAccount, "gemini-x", 128);

        // 키 파일이 서비스 계정 키로 읽히지 않는다 — SDK client 를 여는 데서 실패한다. 빈 키의 HTTP 요청은 나가지 않는다.
        assertThatThrownBy(() -> backend.search("q"))
                .isInstanceOf(WebSearchBackend.WebSearchException.class)
                .hasMessageContaining("service-account key file");
    }
}
