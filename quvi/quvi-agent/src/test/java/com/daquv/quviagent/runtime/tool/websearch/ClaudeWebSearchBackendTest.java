package com.daquv.quviagent.runtime.tool.websearch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.support.JsonMappers;

/**
 * Purpose: boundary — Anthropic Messages API 의 {@code web_search} 응답에서 답은 text 블록을 이은 것이고, 출처는 검색 결과와
 * 인용의 url 을 겹치지 않게 모은 것이며, 검색 도구의 실패(HTTP 200 안의 error_code)와 출처 없이 멈춘 답(pause_turn), 전체가 오류이거나 비어 있는
 * 응답은 "찾은 것 없음"이 아니라 실패다.
 *
 * Rule: WS-C2, WS-I5
 */
class ClaudeWebSearchBackendTest {

    @Test
    void anyConnectionUrlLeadsToTheSameServersMessagesPath() {
        assertThat(ClaudeWebSearchBackend.messagesUrl("https://api.example.com/v1/messages"))
                .isEqualTo("https://api.example.com/v1/messages");
        assertThat(ClaudeWebSearchBackend.messagesUrl("https://gw.example.com/v1"))
                .isEqualTo("https://gw.example.com/v1/messages");
        assertThat(ClaudeWebSearchBackend.messagesUrl("https://gw.example.com"))
                .isEqualTo("https://gw.example.com/v1/messages");
    }

    @Test
    void answerJoinsTextBlocksAndSourcesAreDeduplicated() throws Exception {
        String body = """
                {"stop_reason":"end_turn","content":[
                  {"type":"server_tool_use","id":"s1","name":"web_search","input":{"query":"STS316L"}},
                  {"type":"web_search_tool_result","tool_use_id":"s1","content":[
                    {"type":"web_search_result","url":"https://a.example","title":"A"},
                    {"type":"web_search_result","url":"https://b.example","title":"B"}]},
                  {"type":"text","text":"C is at most 0.030%.","citations":[
                    {"type":"web_search_result_location","url":"https://a.example","title":"A","cited_text":"0.030"}]},
                  {"type":"text","text":" Cr is 16 to 18%."}]}
                """;
        WebSearchBackend.Result r = ClaudeWebSearchBackend.parse(JsonMappers.DEFAULT.readTree(body));
        assertThat(r.answer()).isEqualTo("C is at most 0.030%. Cr is 16 to 18%.");
        assertThat(r.sources()).extracting(WebSearchBackend.Source::url)
                .containsExactly("https://a.example", "https://b.example");
        assertThat(r.truncated()).isFalse();
    }

    @Test
    void aSearchToolErrorIsAFailureAndMaxTokensIsTruncated() throws Exception {
        String failed = """
                {"stop_reason":"end_turn","content":[{"type":"web_search_tool_result","tool_use_id":"s1",
                  "content":{"type":"web_search_tool_result_error","error_code":"too_many_requests"}}]}
                """;
        assertThatThrownBy(() -> ClaudeWebSearchBackend.parse(JsonMappers.DEFAULT.readTree(failed)))
                .hasMessageContaining("too_many_requests");

        String cut = """
                {"stop_reason":"max_tokens","content":[{"type":"text","text":"partial"}]}
                """;
        assertThat(ClaudeWebSearchBackend.parse(JsonMappers.DEFAULT.readTree(cut)).truncated()).isTrue();
    }

    @Test
    void aPauseBeforeAnySourceIsAFailureAndAPauseIsNotTruncated() throws Exception {
        String pausedEmpty = """
                {"stop_reason":"pause_turn","content":[
                  {"type":"server_tool_use","id":"s1","name":"web_search","input":{"query":"STS316L"}},
                  {"type":"text","text":"I'll keep searching."}]}
                """;
        assertThatThrownBy(() -> ClaudeWebSearchBackend.parse(JsonMappers.DEFAULT.readTree(pausedEmpty)))
                .isInstanceOf(WebSearchBackend.WebSearchException.class);

        String pausedFound = """
                {"stop_reason":"pause_turn","content":[
                  {"type":"web_search_tool_result","tool_use_id":"s1","content":[
                    {"type":"web_search_result","url":"https://a.example","title":"A"}]},
                  {"type":"text","text":"C is at most 0.030%."}]}
                """;
        WebSearchBackend.Result r = ClaudeWebSearchBackend.parse(JsonMappers.DEFAULT.readTree(pausedFound));
        assertThat(r.sources()).extracting(WebSearchBackend.Source::url).containsExactly("https://a.example");
        assertThat(r.truncated()).isFalse();
    }

    @Test
    void aReplyThatIsAnErrorOrHoldsNoReplyIsAFailure() throws Exception {
        String error = """
                {"type":"error","error":{"type":"overloaded_error","message":"Overloaded"}}
                """;
        assertThatThrownBy(() -> ClaudeWebSearchBackend.parse(JsonMappers.DEFAULT.readTree(error)))
                .isInstanceOf(WebSearchBackend.WebSearchException.class)
                .hasMessageContaining("Overloaded");

        assertThatThrownBy(() -> ClaudeWebSearchBackend.parse(JsonMappers.DEFAULT.readTree("")))
                .isInstanceOf(WebSearchBackend.WebSearchException.class);
    }
}
