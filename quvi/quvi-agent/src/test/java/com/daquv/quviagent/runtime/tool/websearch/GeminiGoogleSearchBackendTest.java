package com.daquv.quviagent.runtime.tool.websearch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.support.JsonMappers;

/**
 * Purpose: boundary — Gemini {@code generateContent} 응답(googleSearch 를 켠 호출)에서 답은 생각 part 를 뺀 글이고, 출처는
 * {@code groundingMetadata.groundingChunks[].web} 이며, {@code MAX_TOKENS} 로 끝난 답은 잘린 것으로 읽힌다. 모델 연결 주소가
 * OpenAI 호환으로 적혀 있어도 같은 서버의 고유 경로를 부른다(서버 뿌리 규칙은 셋이 같다).
 * HTTP 200 이어도 전체가 오류이거나 답이 없는 응답은 "찾은 것 없음"이 아니라 실패다.
 *
 * Rule: WS-C2, WS-I3, WS-I5
 */
class GeminiGoogleSearchBackendTest {

    @Test
    void openAiCompatibleConnectionUrlsLeadToTheSameServersNativePath() {
        String want = "https://gw.example.com/v1beta/models/m1:generateContent";
        assertThat(GeminiGoogleSearchBackend.generateContentUrl("https://gw.example.com/v1", "m1")).isEqualTo(want);
        assertThat(GeminiGoogleSearchBackend.generateContentUrl("https://gw.example.com/v1/", "m1")).isEqualTo(want);
        assertThat(GeminiGoogleSearchBackend.generateContentUrl("https://gw.example.com/v1/chat/completions", "m1"))
                .isEqualTo(want);
        assertThat(GeminiGoogleSearchBackend.generateContentUrl("https://gw.example.com/v1beta/openai", "m1"))
                .isEqualTo(want);
        assertThat(GeminiGoogleSearchBackend.generateContentUrl(
                "https://gw.example.com/v1beta/models/other:generateContent", "m1")).isEqualTo(want);
        assertThat(GeminiGoogleSearchBackend.generateContentUrl(
                "https://gw.example.com/v1/models/other:generateContent", "m1"))
                .isEqualTo("https://gw.example.com/v1/models/m1:generateContent");
    }

    @Test
    void answerSkipsThoughtsAndSourcesComeFromGroundingChunks() throws Exception {
        String body = """
                {"candidates":[{"finishReason":"STOP","content":{"role":"model","parts":[
                  {"text":"thinking about it","thought":true},
                  {"text":"C is at most 0.030%."},{"text":" Cr is 16 to 18%."}]},
                  "groundingMetadata":{"webSearchQueries":["STS316L composition"],
                    "groundingChunks":[{"web":{"uri":"https://redirect.example/a","title":"standard.example"}},
                                       {"web":{"uri":"https://redirect.example/b","title":"steel.example"}}]}}]}
                """;
        WebSearchBackend.Result r = GeminiGoogleSearchBackend.parse(JsonMappers.DEFAULT.readTree(body));
        assertThat(r.answer()).isEqualTo("C is at most 0.030%. Cr is 16 to 18%.");
        assertThat(r.sources()).extracting(WebSearchBackend.Source::url)
                .containsExactly("https://redirect.example/a", "https://redirect.example/b");
        assertThat(r.sources()).extracting(WebSearchBackend.Source::title)
                .containsExactly("standard.example", "steel.example");
        assertThat(r.truncated()).isFalse();
    }

    @Test
    void anAnswerCutAtTheOutputLimitIsTruncatedAndNoGroundingMeansNoSources() throws Exception {
        String body = """
                {"candidates":[{"finishReason":"MAX_TOKENS","content":{"parts":[{"text":"partial"}]}}]}
                """;
        WebSearchBackend.Result r = GeminiGoogleSearchBackend.parse(JsonMappers.DEFAULT.readTree(body));
        assertThat(r.truncated()).isTrue();
        assertThat(r.sources()).isEmpty();
    }

    @Test
    void aReplyThatIsAnErrorOrHoldsNoReplyIsAFailure() throws Exception {
        String error = """
                {"error":{"code":503,"message":"The model is overloaded.","status":"UNAVAILABLE"}}
                """;
        assertThatThrownBy(() -> GeminiGoogleSearchBackend.parse(JsonMappers.DEFAULT.readTree(error)))
                .isInstanceOf(WebSearchBackend.WebSearchException.class)
                .hasMessageContaining("The model is overloaded.");

        String blocked = """
                {"promptFeedback":{"blockReason":"SAFETY"}}
                """;
        assertThatThrownBy(() -> GeminiGoogleSearchBackend.parse(JsonMappers.DEFAULT.readTree(blocked)))
                .isInstanceOf(WebSearchBackend.WebSearchException.class)
                .hasMessageContaining("SAFETY");

        assertThatThrownBy(() -> GeminiGoogleSearchBackend.parse(JsonMappers.DEFAULT.readTree("{\"candidates\":[]}")))
                .isInstanceOf(WebSearchBackend.WebSearchException.class);
        assertThatThrownBy(() -> GeminiGoogleSearchBackend.parse(JsonMappers.DEFAULT.readTree("")))
                .isInstanceOf(WebSearchBackend.WebSearchException.class);
    }
}
