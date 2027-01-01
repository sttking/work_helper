package com.daquv.quvi.service.answertemplate;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — 답 템플릿 구멍의 식은 겹친 깊이와 길이가 상한을 넘으면 파싱에서 거절된다. 겹친 괄호·단항 마이너스·not,
 * 길게 이어진 {@code a+a+…} 가 파서나 평가기의 재귀로 StackOverflowError 를 내 요청을 깨지 않고, agent 가 고칠 수 있는
 * 구멍의 문제로 돌아온다.
 */
class NestingDepthBoundTest {

    private final AnswerTemplateRenderer renderer = new AnswerTemplateRenderer();

    @Test
    void aDeepOrLongHoleIsAProblemNotAStackOverflow() {
        String[] expressions = {
                "(".repeat(100_000) + "1" + ")".repeat(100_000),
                "-".repeat(100_000) + "1",
                "not ".repeat(100_000) + "True",
                "1" + "+1".repeat(100_000),
                "Table1['cnt']" + "[0]".repeat(100_000),
                "(".repeat(100) + "1" + ")".repeat(100),
                "-".repeat(200) + "1",
                "not ".repeat(200) + "True",
                "2" + "**2".repeat(100),
                "abs(".repeat(100) + "1" + ")".repeat(100),
                "1 if True else ".repeat(100) + "1"};
        for (String expression : expressions) {
            AnswerTemplateRenderer.Filled filled = renderer.fill("{" + expression + "}", ResultFixture.sample());
            assertThat(filled.problems()).as(expression.substring(0, Math.min(40, expression.length())))
                    .singleElement()
                    .satisfies(p -> assertThat(p.rule()).isEqualTo(TemplateRule.SYNTAX));
        }
    }

    @Test
    void ordinaryNestingStillWorks() {
        assertThat(ResultFixture.value("(".repeat(20) + "1" + ")".repeat(20), ResultFixture.sample())).isEqualTo("1");
        assertThat(ResultFixture.value("-".repeat(20) + "1", ResultFixture.sample())).isEqualTo("1");
        assertThat(ResultFixture.value("not not True", ResultFixture.sample())).isEqualTo("True");
        assertThat(ResultFixture.value("1" + "+1".repeat(99), ResultFixture.sample())).isEqualTo("100");
        assertThat(ResultFixture.value("round(abs(-(Table1['amt'].sum() - 100)) / 3, 1)", ResultFixture.sample()))
                .isEqualTo("13.0");
    }
}
