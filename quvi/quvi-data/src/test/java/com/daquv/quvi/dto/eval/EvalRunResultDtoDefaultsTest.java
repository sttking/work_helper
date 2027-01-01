package com.daquv.quvi.dto.eval;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 실행 결과 DTO 의 기본값은 만드는 길(생성자·builder)과 무관하게 같다. 호출 열을 싣지 않은 builder 가 null 을 내면 그 값을
 * 읽는 화면·요약이 빈 열과 없음을 구분해야 한다.
 */
class EvalRunResultDtoDefaultsTest {

    @Test
    void theBuilderAndTheConstructorAgreeOnTheEmptyDefaults() {
        EvalRunResultDto built = EvalRunResultDto.builder().build();
        EvalRunResultDto constructed = new EvalRunResultDto();

        assertThat(built.getToolCallSteps()).isEmpty();
        assertThat(built.getToolCallCounts()).isEmpty();
        assertThat(constructed.getToolCallSteps()).isEmpty();
        assertThat(constructed.getToolCallCounts()).isEmpty();
    }
}
