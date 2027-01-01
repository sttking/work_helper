package com.daquv.quvi.service.sl.retrieval;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.service.sl.expr.ExpressionMatcher.ExpressionCandidate;
import com.daquv.quvi.service.sl.expr.ExpressionMatcher.MatchExpressionsBatchItem;

/**
 * Purpose: invariant — <b>라벨 결과를 바꾸는 입력은 하나라도 바뀌면 지문이 바뀐다.</b>
 *
 * <p>지문이 같으면 라벨을 분석 없이 재사용하므로, 지문에 빠진 입력이 결과를 바꾸면 틀린 라벨이
 * 조용히 나간다. 입력은 dialect, expression 의 id 와 body, test 의 id 와 gold SQL 과 질문이다.
 * 반대로 같은 내용을 다른 순서로 읽은 것은 같은 지문이어야 재사용이 걸린다.
 */
class LabelFingerprintTest {

    private static final List<ExpressionCandidate> EXPRS = List.of(
            new ExpressionCandidate(1, "SUM(amt)"),
            new ExpressionCandidate(2, "COUNT(id)"));
    private static final List<MatchExpressionsBatchItem> TESTS = List.of(
            new MatchExpressionsBatchItem(10, "SELECT SUM(amt) FROM t"),
            new MatchExpressionsBatchItem(11, "SELECT COUNT(id) FROM t"));
    private static final Map<Long, String> QUESTIONS = Map.of(10L, "총 금액", 11L, "건수");

    private static String base() {
        return ExpressionEvalCaseLabelLoader.fingerprint(EXPRS, TESTS, QUESTIONS, "postgres");
    }

    @Test
    @DisplayName("같은 내용을 다른 순서로 읽으면 같은 지문이다")
    void orderDoesNotMatter() {
        String reordered = ExpressionEvalCaseLabelLoader.fingerprint(
                List.of(EXPRS.get(1), EXPRS.get(0)), List.of(TESTS.get(1), TESTS.get(0)),
                QUESTIONS, "postgres");

        assertThat(reordered).isEqualTo(base());
    }

    @Test
    @DisplayName("dialect 가 바뀌면 지문이 바뀐다")
    void dialectChangesFingerprint() {
        assertThat(ExpressionEvalCaseLabelLoader.fingerprint(EXPRS, TESTS, QUESTIONS, "oracle"))
                .isNotEqualTo(base());
        assertThat(ExpressionEvalCaseLabelLoader.fingerprint(EXPRS, TESTS, QUESTIONS, null))
                .isNotEqualTo(base());
    }

    @Test
    @DisplayName("expression 의 body 가 바뀌거나, body 가 같아도 id 가 바뀌면 지문이 바뀐다")
    void expressionBodyAndIdChangeFingerprint() {
        List<ExpressionCandidate> bodyChanged = List.of(
                new ExpressionCandidate(1, "SUM(net_amt)"), EXPRS.get(1));
        List<ExpressionCandidate> idChanged = List.of(
                new ExpressionCandidate(3, "SUM(amt)"), EXPRS.get(1));

        assertThat(ExpressionEvalCaseLabelLoader.fingerprint(bodyChanged, TESTS, QUESTIONS, "postgres"))
                .isNotEqualTo(base());
        assertThat(ExpressionEvalCaseLabelLoader.fingerprint(idChanged, TESTS, QUESTIONS, "postgres"))
                .isNotEqualTo(base());
    }

    @Test
    @DisplayName("gold SQL 이나 질문이 바뀌면 지문이 바뀐다")
    void goldSqlAndQuestionChangeFingerprint() {
        List<MatchExpressionsBatchItem> goldChanged = List.of(
                TESTS.get(0), new MatchExpressionsBatchItem(11, "SELECT COUNT(*) FROM t"));
        Map<Long, String> questionChanged = Map.of(10L, "총 금액", 11L, "거래 건수");

        assertThat(ExpressionEvalCaseLabelLoader.fingerprint(EXPRS, goldChanged, QUESTIONS, "postgres"))
                .isNotEqualTo(base());
        assertThat(ExpressionEvalCaseLabelLoader.fingerprint(EXPRS, TESTS, questionChanged, "postgres"))
                .isNotEqualTo(base());
    }
}
