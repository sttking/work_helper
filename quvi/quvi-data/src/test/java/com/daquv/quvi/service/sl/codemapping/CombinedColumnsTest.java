package com.daquv.quvi.service.sl.codemapping;

import com.daquv.quvi.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: property — 조합 컬럼의 폭 검사는 문자 수가 아니라 UTF-8 바이트로 잰다. 저장 column 폭이 바이트인 DBMS 에서
 * 한글 식별자가 문자 수 검사만 지나면 저장에서 DB 오류(500)가 된다.
 */
class CombinedColumnsTest {

    @Test
    @DisplayName("한글 식별자는 문자 수가 1000 이하여도 UTF-8 1000바이트를 넘으면 거부한다")
    void rejectsByBytesNotCharacters() {
        // "T.열열…,U.값" — 열 하나가 3바이트라 400자여도 1200바이트다.
        String wide = "T." + "열".repeat(400) + ",U.값";
        assertThat(wide.length()).isLessThan(CombinedColumns.MAX_BYTES);

        assertThatThrownBy(() -> CombinedColumns.normalize(wide))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("바이트");
    }

    @Test
    @DisplayName("UTF-8 1000바이트 이하면 통과한다")
    void acceptsWithinBytes() {
        // "T." + 열 300자(900바이트) + ",U.A" = 2 + 900 + 4 = 906바이트
        String ok = "T." + "열".repeat(300) + ",U.A";
        assertThat(CombinedColumns.normalize(ok)).isEqualTo(ok);
    }
}
