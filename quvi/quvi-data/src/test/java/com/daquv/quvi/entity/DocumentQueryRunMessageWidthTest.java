package com.daquv.quvi.entity;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

/**
 * Purpose: incident — Document Query 실행 문구를 글자 수로 4000 에서 잘라, 1,334 자 이상의 한글 실패 문구가 바이트로 재는
 * DBMS(Oracle 등)에서 컬럼 폭을 넘었고 실패 상태 기록까지 함께 사라졌다 (#2551). 실행 문구는 UTF-8 바이트로 자른다.
 */
class DocumentQueryRunMessageWidthTest {

    @Test
    void aLongKoreanFailureMessageFitsTheColumnInBytes() {
        DocumentQuery query = DocumentQuery.builder().build();

        query.recordRun(DocumentQuery.STATUS_FAILED, "실".repeat(2000));

        assertThat(query.getLastRunStatus()).isEqualTo(DocumentQuery.STATUS_FAILED);
        assertThat(query.getLastRunMessage().getBytes(StandardCharsets.UTF_8).length)
                .isLessThanOrEqualTo(DocumentQuery.MAX_RUN_MESSAGE)
                .isGreaterThan(DocumentQuery.MAX_RUN_MESSAGE - 3);
    }
}
