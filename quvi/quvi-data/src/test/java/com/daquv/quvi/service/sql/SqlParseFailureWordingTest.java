package com.daquv.quvi.service.sql;

import com.daquv.quvi.service.sql.analyze.SqlCompiler;
import com.daquv.quvi.service.sql.analyze.SqlCompiler.Compilation;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-09-16. 우리 파서가 못 읽은 gold SQL 이 "gold SQL 을 실행할 수 없습니다"
 * 로만 나가 DB 오류처럼 보였고, 케이스 소유자는 DB 에서 멀쩡히 도는 제 SQL 을 고치러 갔다.
 */
@DisplayName("파싱 실패 사유는 그것이 DB 가 아니라 우리 단계의 실패임을 밝힌다")
class SqlParseFailureWordingTest {

    @Test
    @DisplayName("DB 오류가 아니라는 것과 위치가 어긋날 수 있다는 것을 함께 알린다")
    void namesTheStageAndDoubtsThePosition() {
        String reason = SqlFailures.parseFailure("식별자가 올 자리에 ')' (line 4, col 16)");

        assertThat(reason)
                .contains("구문 트리로 분해하지 못했습니다")
                .contains("DB 가 낸 오류가 아니")
                .contains("실제 원인보다 앞일 수 있습니다")
                .contains("식별자가 올 자리에 ')' (line 4, col 16)");
    }

    @Test
    @DisplayName("원문 사유가 없어도 단계는 알린다")
    void survivesAMissingReason() {
        assertThat(SqlFailures.parseFailure(null)).contains("구문 트리로 분해하지 못했습니다");
        assertThat(SqlFailures.parseFailure("  ")).doesNotContain(":");
    }

    /**
     * 이 문구가 걸리는 자리는 {@code isValid=false} 하나뿐이어야 한다 — 쓰기문·복수문 거부는
     * 파서가 읽어 낸 뒤의 <b>정책</b> 판정이라 DB 에서도 똑같이 막힌다. 섞이면 문구가 거짓이 된다.
     */
    @Test
    @DisplayName("쓰기문·복수문 거부는 파싱 실패가 아니다")
    void policyRejectionsAreNotParseFailures() {
        Compilation write = SqlCompiler.compile("UPDATE t SET a = 1", "oracle");
        Compilation many = SqlCompiler.compile("SELECT 1 FROM t; SELECT 2 FROM t", "oracle");
        Compilation broken = SqlCompiler.compile("SELECT ERPUSER.((", "oracle");

        assertThat(write.valid()).isTrue();
        assertThat(many.valid()).isTrue();
        assertThat(broken.valid()).isFalse();
    }
}
