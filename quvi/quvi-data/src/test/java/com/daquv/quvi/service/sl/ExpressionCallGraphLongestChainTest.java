package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.expr.ExpressionCallGraph;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.sqlast.dialect.Dialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.parallel.Isolated;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — 가장 긴 호출 사슬과 고리 찾기는 expression·호출 수에 선형이다: 층마다 같은 하위 expression 둘을
 *          부르는 다이아몬드(경로 2ⁿ 개)도 한 번씩만 훑는다. 사슬은 길이가 같으면 먼저 부른 쪽을 따르고, 고리는 그 고리를 준다.
 *
 * <p>{@code @Isolated}: 걸린 시간에 상한을 둔다.
 */
@Isolated
@DisplayName("Expression 호출 그래프 — 가장 긴 사슬과 고리")
class ExpressionCallGraphLongestChainTest {

    private static final Dialect POSTGRES = Dialect.of("postgres");

    @Test
    @Timeout(value = 10, unit = TimeUnit.SECONDS)
    @DisplayName("층마다 둘을 부르는 60 층 다이아몬드도 모든 경로를 훑지 않고 가장 긴 사슬을 준다")
    void diamondIsNotExponential() {
        int layers = 60;
        List<SemanticExpression> expressions = new ArrayList<>();
        expressions.add(expr("root", "EXPRESSION('a1') AND EXPRESSION('b1')"));
        for (int i = 1; i < layers; i++) {
            String body = "EXPRESSION('a" + (i + 1) + "') AND EXPRESSION('b" + (i + 1) + "')";
            expressions.add(expr("a" + i, body));
            expressions.add(expr("b" + i, body));
        }
        expressions.add(expr("a" + layers, "TB.x = 1"));
        expressions.add(expr("b" + layers, "TB.x = 2"));

        List<String> chain = ExpressionCallGraph.of(expressions, POSTGRES).longestChainOrCycle("root");

        List<String> expected = new ArrayList<>();
        expected.add("root");
        for (int i = 1; i <= layers; i++) expected.add("a" + i);
        assertThat(chain).containsExactlyElementsOf(expected);
    }

    @Test
    @DisplayName("이미 훑은 갈래를 거쳐도 더 긴 사슬이 고려된다")
    void sharedCalleeKeepsTheLongerBranch() {
        ExpressionCallGraph graph = ExpressionCallGraph.of(List.of(
                expr("Root", "EXPRESSION('short') AND EXPRESSION('long')"),
                expr("short", "EXPRESSION('leaf')"),
                expr("long", "EXPRESSION('mid')"),
                expr("mid", "EXPRESSION('leaf')"),
                expr("leaf", "TB.x = 1")), POSTGRES);

        assertThat(graph.longestChainOrCycle("root")).containsExactly("Root", "long", "mid", "leaf");
    }

    @Test
    @DisplayName("다이아몬드 아래의 고리는 고리 그대로 준다 — 첫 항목 = 마지막 항목")
    void cycleBelowADiamond() {
        ExpressionCallGraph graph = ExpressionCallGraph.of(List.of(
                expr("root", "EXPRESSION('a') AND EXPRESSION('b')"),
                expr("a", "EXPRESSION('c')"),
                expr("b", "EXPRESSION('c')"),
                expr("c", "EXPRESSION('d')"),
                expr("d", "EXPRESSION('c')")), POSTGRES);

        assertThat(graph.longestChainOrCycle("root")).containsExactly("c", "d", "c");
    }

    private static SemanticExpression expr(String name, String body) {
        return SemanticExpression.builder().name(name).expr(body).referenceable(true).build();
    }
}
