package com.daquv.quvi.service.sl;

import com.daquv.quvi.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — Expression·Join 이름은 {@code [[이름]]} 인용과 섞이는 글자(점·대괄호·줄바꿈)를 쓸 수 없고,
 *          비어 있거나 한도를 넘을 수 없다. 바깥 공백만 다듬는다.
 *
 * Rule: SL-I21
 */
class SemanticNameRulesTest {

    @Test
    @DisplayName("바깥 공백만 다듬고 한글·영문·밑줄·숫자는 그대로 둔다")
    void acceptsPlainNames() {
        assertThat(SemanticNameRules.validated("  일반예금_과목 ")).isEqualTo("일반예금_과목");
        assertThat(SemanticNameRules.validated("orders_Join2")).isEqualTo("orders_Join2");
    }

    @Test
    @DisplayName("점·대괄호·줄바꿈은 [[테이블.컬럼]] 인용과 섞여 거부된다")
    void rejectsCitationSyntaxCharacters() {
        for (String bad : new String[] {"a.b", "a[b", "a]b", "a\nb", "[[x]]"}) {
            assertThatThrownBy(() -> SemanticNameRules.validated(bad))
                    .as(bad).isInstanceOf(BusinessException.class);
        }
    }

    @Test
    @DisplayName("비어 있거나 UTF-8 255바이트를 넘으면 거부된다 — Oracle 의 VARCHAR(255) 는 바이트 단위다")
    void rejectsBlankAndTooLong() {
        assertThatThrownBy(() -> SemanticNameRules.validated("  ")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> SemanticNameRules.validated(null)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> SemanticNameRules.validated("a".repeat(256))).isInstanceOf(BusinessException.class);
        assertThat(SemanticNameRules.validated("a".repeat(255))).hasSize(255);
        assertThatThrownBy(() -> SemanticNameRules.validated("가".repeat(86)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("255바이트");
        assertThat(SemanticNameRules.validated("가".repeat(85))).hasSize(85);
    }
}
