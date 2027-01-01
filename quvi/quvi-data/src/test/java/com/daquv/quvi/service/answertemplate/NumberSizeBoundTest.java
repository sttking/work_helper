package com.daquv.quvi.service.answertemplate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.parallel.Isolated;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — 답 템플릿의 정확한 수는 정수부·소수부 각각 {@link ValueArithmetic#MAX_DIGITS} 자리를 넘으면 계산 전에
 * 거절된다. 열한 글자 리터럴({@code 1e999999999})이나 연산을 겹쳐 키운 수가 요청 스레드에서 분 단위 CPU 를 쓰거나 힙을 다 써
 * 인스턴스의 모든 turn 을 넘어뜨리지 않고, agent 가 고칠 수 있는 문제로 돌아온다.
 */
@Isolated
class NumberSizeBoundTest {

    private final AnswerTemplateRenderer renderer = new AnswerTemplateRenderer();

    @Test
    @Timeout(5)
    void anOversizedNumberIsAProblemNotAStall() {
        String[] holes = {
                "{1e999999999}", "{1e50000000 + 1}", "{0e-999999999}", "{1e-50000000 * 2}",
                "{round(1e999999999)}", "{int(1e999999999)}", "{1e999999999 // 1}", "{1e999999999 % 7}",
                "{1e999999999:.2f}", "{1e999 ** 500000}", "{(1e999 * 1e999) * 1e999}",
                "{" + "7".repeat(1001) + "}", "{" + "7".repeat(5_000_000) + "}"};
        for (String hole : holes) {
            AnswerTemplateRenderer.Filled filled = renderer.fill(hole, ResultFixture.sample());
            assertThat(filled.problems()).as(hole.length() > 40 ? hole.substring(0, 40) : hole).singleElement()
                    .satisfies(p -> assertThat(p.rule()).isEqualTo(TemplateRule.OTHER));
        }
    }

    @Test
    void numbersWithinTheBoundStillWork() {
        assertThat(ResultFixture.value("1e3", ResultFixture.sample())).isEqualTo("1000");
        assertThat(ResultFixture.value("1.5e-3 * 2", ResultFixture.sample())).isEqualTo("0.0030");
        assertThat(ResultFixture.value("1e999 * 10", ResultFixture.sample())).hasSize(1001);
        assertThat(ResultFixture.value("7".repeat(1000) + " % 10", ResultFixture.sample())).isEqualTo("7");
    }
}
