package com.daquv.quvi.service.tooltuning;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.service.tooltuning.ResponseRule.Mode;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 응답 규칙은 모델이 보는 문구만 고친다. 오류 응답은 고친 뒤에도 오류 응답이고(`isError` 판정이 안
 * 바뀐다), 봉투 뒤에 이어 붙은 꼬리는 그대로이며, 규칙이 맞지 않거나 봉투가 아닌 응답은 한 글자도 안 바뀐다.
 *
 * Rule: CTX-C13, CTX-A12
 */
class ResponseRewriterTest {

    private static final String ERROR = ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "versionId is not set");

    private static ResponseRule rule(String id, String code, String contains, Mode mode, String text) {
        return new ResponseRule(id, "ExecuteSql", code, contains, mode, text);
    }

    @Test
    void replacedErrorStaysAnError() {
        var result = ResponseRewriter.apply(List.of(
                rule("r1", "PRECONDITION_NOT_MET", null, Mode.REPLACE, "Call ListTables first.")), "ExecuteSql", ERROR);

        assertThat(ToolResponse.isError(result.response())).isTrue();
        assertThat(result.response()).contains("\"message\":\"Call ListTables first.\"")
                .contains("\"code\":\"PRECONDITION_NOT_MET\"").doesNotContain("versionId is not set");
        assertThat(result.appliedRuleIds()).containsExactly("r1");
    }

    @Test
    void appendKeepsTheOriginalMessage() {
        var result = ResponseRewriter.apply(List.of(
                rule("r1", "PRECONDITION_NOT_MET", null, Mode.APPEND, "Then retry.")), "ExecuteSql", ERROR);

        assertThat(result.response()).contains("\"message\":\"versionId is not set Then retry.\"");
    }

    @Test
    void verbatimTailAfterTheEnvelopeSurvives() {
        String withTail = ToolResponse.errorWithVerbatim(ToolResponse.OLD_STRING_NOT_FOUND, "no match", "line1\nline2 \"q\"");

        var result = ResponseRewriter.apply(List.of(
                rule("r1", "OLD_STRING_NOT_FOUND", null, Mode.REPLACE, "Read the file again.")), "ExecuteSql", withTail);

        assertThat(result.response()).endsWith("\n\nline1\nline2 \"q\"").contains("Read the file again.");
    }

    @Test
    void containsIsMatchedAgainstTheOriginalMessageNotAnEarlierRewrite() {
        var result = ResponseRewriter.apply(List.of(
                rule("r1", "PRECONDITION_NOT_MET", null, Mode.REPLACE, "rewritten"),
                rule("r2", "PRECONDITION_NOT_MET", "versionId", Mode.APPEND, "tail")), "ExecuteSql", ERROR);

        assertThat(result.appliedRuleIds()).containsExactly("r1", "r2");
        assertThat(result.response()).contains("\"message\":\"rewritten tail\"");
    }

    @Test
    void ruleThatDoesNotMatchLeavesTheResponseUntouched() {
        List<ResponseRule> rules = List.of(
                rule("other-code", "SQL_EXECUTION_ERROR", null, Mode.REPLACE, "x"),
                rule("other-text", "PRECONDITION_NOT_MET", "something else", Mode.REPLACE, "x"),
                new ResponseRule("other-tool", "GetTableSchema", "PRECONDITION_NOT_MET", null, Mode.REPLACE, "x"));

        var result = ResponseRewriter.apply(rules, "ExecuteSql", ERROR);

        assertThat(result.response()).isSameAs(ERROR);
        assertThat(result.appliedRuleIds()).isEmpty();
    }

    @Test
    void successResponseOnlyGetsTextAppendedAndDataIsUntouched() {
        String ok = ToolResponse.success(java.util.Map.of("rows", 3));

        var result = ResponseRewriter.apply(List.of(
                rule("s1", ResponseRule.SUCCESS, null, Mode.APPEND, "Summarise in one line.")), "ExecuteSql", ok);

        assertThat(result.response()).startsWith(ok).endsWith("\n\nSummarise in one line.");
        assertThat(ToolResponse.isError(result.response())).isFalse();
    }

    @Test
    void responseThatIsNotAnEnvelopeIsNeverTouched() {
        String raw = "plain text from a remote MCP server";

        assertThat(ResponseRewriter.apply(List.of(
                rule("r1", "PRECONDITION_NOT_MET", null, Mode.REPLACE, "x")), "ExecuteSql", raw).response()).isSameAs(raw);
        assertThat(ResponseRewriter.apply(List.of(
                rule("s1", ResponseRule.SUCCESS, null, Mode.APPEND, "x")), "ExecuteSql", raw).response()).isSameAs(raw);
    }

    @Test
    void toolNameIsMatchedIgnoringCase() {
        var result = ResponseRewriter.apply(List.of(
                new ResponseRule("r1", "executesql", "PRECONDITION_NOT_MET", null, Mode.REPLACE, "x")), "ExecuteSql", ERROR);

        assertThat(result.appliedRuleIds()).containsExactly("r1");
    }
}
