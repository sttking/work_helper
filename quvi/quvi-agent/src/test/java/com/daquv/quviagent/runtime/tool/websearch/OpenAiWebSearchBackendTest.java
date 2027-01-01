package com.daquv.quviagent.runtime.tool.websearch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.support.JsonMappers;

/**
 * Purpose: boundary — OpenAI Responses API 의 {@code web_search} 응답에서 답은 message 의 output_text 이고, 출처는 그 글의
 * url_citation 이며, 출력 상한에서 멈춘 응답(status incomplete)은 잘린 것으로 읽히고, 출처 없이 검색 단계가 실패한
 * 응답(HTTP 200 안의 web_search_call status failed)과 전체가 실패했거나 비어 있는 응답은
 * "찾은 것 없음"이 아니라 실패다.
 *
 * Rule: WS-C2, WS-I5
 */
class OpenAiWebSearchBackendTest {

    @Test
    void anyConnectionUrlLeadsToTheSameServersResponsesPath() {
        assertThat(OpenAiWebSearchBackend.responsesUrl("https://api.example.com/v1"))
                .isEqualTo("https://api.example.com/v1/responses");
        assertThat(OpenAiWebSearchBackend.responsesUrl("https://gw.example.com/v1/chat/completions"))
                .isEqualTo("https://gw.example.com/v1/responses");
    }

    @Test
    void answerAndCitationsComeFromTheMessage() throws Exception {
        String body = """
                {"status":"completed","output":[
                  {"type":"web_search_call","id":"ws1","status":"completed"},
                  {"type":"message","role":"assistant","content":[
                    {"type":"output_text","text":"Nickel rose this week.","annotations":[
                      {"type":"url_citation","url":"https://a.example","title":"A","start_index":0,"end_index":10},
                      {"type":"url_citation","url":"https://a.example","title":"A","start_index":11,"end_index":20}]}]}]}
                """;
        WebSearchBackend.Result r = OpenAiWebSearchBackend.parse(JsonMappers.DEFAULT.readTree(body));
        assertThat(r.answer()).isEqualTo("Nickel rose this week.");
        assertThat(r.sources()).extracting(WebSearchBackend.Source::url).containsExactly("https://a.example");
        assertThat(r.truncated()).isFalse();
    }

    @Test
    void incompleteAtTheOutputLimitIsTruncated() throws Exception {
        String body = """
                {"status":"incomplete","incomplete_details":{"reason":"max_output_tokens"},"output":[]}
                """;
        assertThat(OpenAiWebSearchBackend.parse(JsonMappers.DEFAULT.readTree(body)).truncated()).isTrue();
    }

    @Test
    void aFailedSearchStepWithNoSourceIsAFailure() throws Exception {
        String failed = """
                {"status":"completed","output":[
                  {"type":"web_search_call","id":"ws1","status":"failed"},
                  {"type":"message","role":"assistant","content":[
                    {"type":"output_text","text":"Nickel probably rose.","annotations":[]}]}]}
                """;
        assertThatThrownBy(() -> OpenAiWebSearchBackend.parse(JsonMappers.DEFAULT.readTree(failed)))
                .isInstanceOf(WebSearchBackend.WebSearchException.class)
                .hasMessageContaining("web_search_call failed");

        String partlyFailed = """
                {"status":"completed","output":[
                  {"type":"web_search_call","id":"ws1","status":"failed"},
                  {"type":"web_search_call","id":"ws2","status":"completed"},
                  {"type":"message","role":"assistant","content":[
                    {"type":"output_text","text":"Nickel rose.","annotations":[
                      {"type":"url_citation","url":"https://a.example","title":"A","start_index":0,"end_index":6}]}]}]}
                """;
        assertThat(OpenAiWebSearchBackend.parse(JsonMappers.DEFAULT.readTree(partlyFailed)).sources())
                .extracting(WebSearchBackend.Source::url).containsExactly("https://a.example");
    }

    @Test
    void aReplyThatIsAnErrorOrHoldsNoReplyIsAFailure() throws Exception {
        String failed = """
                {"status":"failed","error":{"code":"server_error","message":"upstream is down"},"output":[]}
                """;
        assertThatThrownBy(() -> OpenAiWebSearchBackend.parse(JsonMappers.DEFAULT.readTree(failed)))
                .isInstanceOf(WebSearchBackend.WebSearchException.class)
                .hasMessageContaining("upstream is down");

        String failedWithoutReason = """
                {"status":"failed","error":null,"output":[]}
                """;
        assertThatThrownBy(() -> OpenAiWebSearchBackend.parse(JsonMappers.DEFAULT.readTree(failedWithoutReason)))
                .isInstanceOf(WebSearchBackend.WebSearchException.class)
                .hasMessageContaining("failed");

        assertThatThrownBy(() -> OpenAiWebSearchBackend.parse(JsonMappers.DEFAULT.readTree("")))
                .isInstanceOf(WebSearchBackend.WebSearchException.class);
    }

    @Test
    void aCompletedReplyWithNoSourceStaysAnUngroundedResult() throws Exception {
        String body = """
                {"status":"completed","error":null,"output":[
                  {"type":"message","role":"assistant","content":[
                    {"type":"output_text","text":"Nothing was found.","annotations":[]}]}]}
                """;
        WebSearchBackend.Result r = OpenAiWebSearchBackend.parse(JsonMappers.DEFAULT.readTree(body));
        assertThat(r.answer()).isEqualTo("Nothing was found.");
        assertThat(r.sources()).isEmpty();
    }
}
