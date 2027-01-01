package com.daquv.quvi.service.answertemplate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — 답 템플릿의 거듭제곱은 계산 전에 결과 크기로 거절된다. 겹친 {@code **} 하나가 요청 스레드에서 분 단위
 * CPU 를 쓰거나 힙을 다 써 인스턴스의 모든 turn 을 넘어뜨리지 않고, agent 가 고칠 수 있는 문제로 돌아온다.
 */
class PowerSizeBoundTest {

    private final AnswerTemplateRenderer renderer = new AnswerTemplateRenderer();

    @Test
    @Timeout(5)
    void aNestedHugePowerIsAProblemNotAStall() {
        for (String hole : new String[] {"{(2 ** 500000) ** 999}", "{(1.1 ** 500000) ** 9}", "{3 ** 9999}"}) {
            AnswerTemplateRenderer.Filled filled = renderer.fill(hole, ResultFixture.sample());
            assertThat(filled.problems()).as(hole).singleElement()
                    .satisfies(p -> assertThat(p.rule()).isEqualTo(TemplateRule.OTHER));
        }
    }

    @Test
    void ordinaryPowersStillWork() {
        assertThat(ResultFixture.value("2 ** 10", ResultFixture.sample())).isEqualTo("1024");
        assertThat(ResultFixture.value("1 ** 500000", ResultFixture.sample())).isEqualTo("1");
        assertThat(ResultFixture.value("1.05 ** 12", ResultFixture.sample())).startsWith("1.79");
    }
}
