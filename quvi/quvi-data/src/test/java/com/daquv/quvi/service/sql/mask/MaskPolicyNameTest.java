package com.daquv.quvi.service.sql.mask;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: boundary — 정책명 상한은 byte 로 센다. 글자 수로 세면 byte 로 세는 DBMS(Oracle)에서 한글 정책명이 검사를
 * 지나 저장 때 ORA-12899 로 실패한다.
 */
class MaskPolicyNameTest {

    @Test
    void theLimitIsCountedInBytes() {
        assertThat(MaskPolicyName.normalize("  정".repeat(1) + "책".repeat(65) + " ")).hasSize(66);
        assertThatThrownBy(() -> MaskPolicyName.normalize("정".repeat(100)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(MaskPolicyName.normalize(null)).isNull();
        assertThat(MaskPolicyName.normalize("  ")).isEmpty();
    }
}
