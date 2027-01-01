package com.daquv.quvi.entity;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — Notation 은 패턴 하나 이상을 쉼표로 나열하고, 패턴마다 구분자가 하나 이상 있고 # 로 시작해
 *          # 로 끝나야 저장된다. 하나라도 그렇지 않으면 조용히 미선언으로 바뀌지 않고 거부된다 — 오타가 저작 누락으로
 *          보이지 않게.
 *
 * Rule: SL-I17
 */
class ColumnNotationTest {

    @Test
    void blankIsUndeclared() {
        assertThat(ColumnNotation.parse("  ")).isNull();
        assertThat(ColumnNotation.parse(null)).isNull();
    }

    @Test
    void wellFormedPatternIsKept() {
        assertThat(ColumnNotation.parse(" ###-####-####### ")).isEqualTo("###-####-#######");
    }

    @Test
    void severalPatternsAreKeptInOrderWithoutDuplicates() {
        assertThat(ColumnNotation.parse("###-####-#######,###-######-#####, ###-####-#######"))
                .isEqualTo("###-####-#######, ###-######-#####");
    }

    @Test
    void oneBadPatternInTheListRejectsTheWhole() {
        assertThatThrownBy(() -> ColumnNotation.parse("####-##, ####-##-##-"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ColumnNotation.parse("####-## or ####/##"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void patternWithoutSeparatorOrWithForeignCharactersOrDanglingSeparatorIsRejected() {
        assertThatThrownBy(() -> ColumnNotation.parse("######")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ColumnNotation.parse("####_##")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ColumnNotation.parse("YYYY-MM")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ColumnNotation.parse("####-")).isInstanceOf(IllegalArgumentException.class);
    }
}
