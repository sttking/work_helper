package com.daquv.quvi.service.sql.mask;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — turn 의 문장 치환은 치환 패턴을 다시 쓰지만, 앞선 치환 뒤에 더해진 값도 다음 치환이 바꾸고
 * 그 값으로 넘친 집합은 본문을 버린다. 다시 쓰는 패턴이 낡으면 나중에 걷은 값이 아무 에러 없이 원본으로 나간다.
 */
class TurnRedactionFollowsGrowingValuesTest {

    private static final String WF = "wf-grow";

    private final MaskedValueRegistry registry = new MaskedValueRegistry();

    @AfterEach
    void clear() {
        registry.clear(WF);
    }

    @Test
    void valueAddedAfterAnEarlierRedactionIsRedactedToo() {
        registry.restore(WF, true, Map.of("홍길동", "H**"), null);
        assertThat(registry.redact(WF, "홍길동 과 김철수")).isEqualTo("H** 과 김철수");

        registry.restore(WF, true, Map.of("김철수", "K**"), null);

        assertThat(registry.redact(WF, "홍길동 과 김철수")).isEqualTo("H** 과 K**");
    }

    @Test
    void growingPastTheLimitAfterAnEarlierRedactionDropsTheBody() {
        registry.restore(WF, true, Map.of("홍길동", "H**"), null);
        assertThat(registry.redact(WF, "홍길동 입니다")).isEqualTo("H** 입니다");

        Map<String, String> many = new HashMap<>();
        for (int i = 0; i < SensitiveMasker.MAX_REDACT_VALUES; i++) {
            many.put("value-" + i, "***");
        }
        registry.restore(WF, true, many, null);

        assertThat(registry.redact(WF, "홍길동 입니다")).isEqualTo(SensitiveMasker.OVERFLOW_MARKER);
    }
}
