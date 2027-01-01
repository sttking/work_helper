package com.daquv.quvi.service.sl.codemapping;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — Code Mapping 수집 상태에 남는 실패 문장은, 운영자가 쓴 수집 문장을 DB 가 거부한 것처럼 사람이 고칠
 * 거절이면 그 사유 그대로이고, 그 밖(연결·저장 실패)이면 정해진 문구와 오류 ID 뿐이다 — 원문(내부 주소·드라이버 문구)은
 * 화면에 오르지 않는다.
 *
 * Rule: SS-I9
 */
class CodeMappingCollectionFailureWordingTest {

    @Test
    void theDatabasesRefusalOfTheCollectionStatementStaysAsWritten() {
        String raw = "Query Execution Failed: ERROR: relation \"code_tbl\" does not exist";

        assertThat(CodeMappingCollectionService.shownFailure(
                new BusinessException(ExceptionMessage.SQL_EXECUTION_FAILED, raw), "req-1")).isEqualTo(raw);
    }

    @Test
    void anyOtherFailureShowsTheFixedWordingAndTheErrorIdOnly() {
        String shown = CodeMappingCollectionService.shownFailure(
                new IllegalStateException("Connection refused: 10.0.0.5:5432"), "req-1");

        assertThat(shown).contains("req-1").doesNotContain("10.0.0.5");
    }
}
