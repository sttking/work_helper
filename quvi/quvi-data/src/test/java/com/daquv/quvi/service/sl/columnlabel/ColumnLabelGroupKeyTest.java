package com.daquv.quvi.service.sl.columnlabel;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: boundary — Label 묶음의 키는 DB 의 GROUP BY 가 정한다. 대소문자·끝 공백을 가리지 않는 collation 에서는 표기가 다른
 * 문구가 한 묶음이고 키는 그중 하나라, 각 행은 문구 그대로가 아니라 그 키에 붙어야 묶음에서 빠지지 않는다.
 */
class ColumnLabelGroupKeyTest {

    @Test
    void aRowJoinsTheKeyTheDatabaseFoldedItInto() {
        List<String> keys = List.of("Amount", "건수");

        assertThat(ColumnLabelManagementService.groupKeyOf("Amount", keys)).isEqualTo("Amount");
        assertThat(ColumnLabelManagementService.groupKeyOf("amount", keys)).isEqualTo("Amount");
        assertThat(ColumnLabelManagementService.groupKeyOf("건수 ", keys)).isEqualTo("건수");
    }

    @Test
    void anExactKeyWinsOverAFoldedOne() {
        assertThat(ColumnLabelManagementService.groupKeyOf("amount", List.of("Amount", "amount"))).isEqualTo("amount");
    }
}
