package com.daquv.quvi.service.expressionlinking;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.service.decision.DecisionNodeSpec;
import com.daquv.quvi.service.decision.DecisionNodes;
import com.daquv.quvi.service.decision.PackedLinkingSpec;
import com.daquv.quvi.service.agent.StandardStep;
import com.daquv.quvi.service.sl.expr.ExprComments;
import com.daquv.quvi.util.JsonMappers;

/**
 * Purpose: invariant — Expression Linking lists every candidate Expression, by name and the description training and
 * serving both cut the same way, and puts one answer slot per Expression after the whole list, so a head reads each slot
 * with every candidate in view; it is a Linking node judged from Eval Cases, with no generation.
 *

 */
class ExpressionLinkingDecisionTest {

    private static final ExpressionLinkingDecision SPEC = ExpressionLinkingDecision.SPEC;
    private static final String USER = "Expressions: {expression_list}\nQuestion: {user_question}";
    private static final List<PackedLinkingSpec.Candidate> CANDIDATES = List.of(
            new PackedLinkingSpec.Candidate("net_sales", "sales minus refunds"),
            new PackedLinkingSpec.Candidate("폐점지점", "문을 닫은 지점의 코드"));

    private static StandardStep step(String system, String user) {
        return new StandardStep(NodeType.EXPRESSION_LINKING, system, user,
                List.of(), null, null, null, false);
    }

    @Test
    void everyAnswerSlotFollowsTheWholeList() {
        DecisionNodeSpec.Prompt prompt = SPEC.renderPacked(step("pick", USER), "monthly net sales", CANDIDATES);

        assertThat(prompt.user()).contains("\"name\" : \"net_sales\"", "\"name\" : \"폐점지점\"", "monthly net sales")
                .doesNotContain("{expression_list}");
        int lastListed = prompt.user().indexOf("\"name\" : \"폐점지점\"");
        assertThat(prompt.user().indexOf("\nnet_sales:")).isGreaterThan(lastListed);
    }

    @Test
    void anExpressionIsDescribedByItsCommentsOrElseItsSqlWholeAndTheSameEverywhere() {
        assertThat(ExpressionLinkingDecision.describe("SUM(amt) /* net\n  sales */")).isEqualTo("net sales");
        assertThat(ExpressionLinkingDecision.describe("SUM(amt)")).isEqualTo("SUM(amt)");
        String cited = "SUM(amt) /* net of [[SALES.refund]] */";
        assertThat(ExpressionLinkingDecision.describe(cited)).as("the authored and the agent-facing text describe alike")
                .isEqualTo(ExpressionLinkingDecision.describe(ExprComments.keyOf(cited))).isEqualTo("net of SALES.refund");
        // 설명 뒤쪽의 「이 질문이면 이 식을 쓴다」가 판정을 가른다 — 자르면 head 는 생성 판정이 보는 것보다 적게 본다
        assertThat(ExpressionLinkingDecision.describe("x /* " + "a".repeat(400) + " use it for refunds */"))
                .hasSize(400 + " use it for refunds".length()).endsWith("use it for refunds");
        var input = JsonMappers.DEFAULT.createObjectNode().put("question", "q").put("expression", "e")
                .put("description", "a".repeat(400));
        assertThat(SPEC.normalize(input).path("description").asText()).hasSize(400);
    }

    @Test
    void itIsALinkingNodeTakenFromEvalCasesAndItsPromptHashFollowsThePrompt() {
        assertThat(SPEC.kind()).isEqualTo(DecisionNodeSpec.Kind.LINKING);
        assertThat(SPEC.packed()).isTrue();
        assertThat(SPEC.importsFromEvalCases()).isTrue();
        assertThat(SPEC.importsFromTrace()).isFalse();
        assertThat(SPEC.meanings().get(0)).isEqualTo(ExpressionLinkingDecision.NEEDED);
        assertThat(DecisionNodes.of(NodeType.EXPRESSION_LINKING)).contains(SPEC);
        assertThat(SPEC.promptHash(step("a", USER))).isNotEqualTo(SPEC.promptHash(step("b", USER)));
    }
}
