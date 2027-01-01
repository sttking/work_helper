package com.daquv.quvi.service.nl2sql;

import com.daquv.quvi.dto.nl2sql.Nl2sqlSqlItem;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 결과 행 CSV 파일은 고객 DB 의 글자를 받은 사람의 Excel 이 수식으로 실행하지 못하게 내고,
 * 숫자는 그대로 둔다.
 */
@DisplayName("결과 행 CSV 는 수식으로 읽히는 칸을 글자로 낸다")
class Nl2sqlRowsFileCsvTest {

    @Test
    @DisplayName("= + - @ 로 시작하는 글자 칸은 ' 가 앞에 붙고, 숫자 칸은 그대로다")
    void leadingFormulaCharactersAreNeutralized() throws Exception {
        Nl2sqlResultRowsService rows = mock(Nl2sqlResultRowsService.class);
        Nl2sqlResultRowsService.RowStream stream = (header, sink) -> {
            header.accept(List.of(new Nl2sqlSqlItem.Column("NM", "=이름", "VARCHAR", "VARCHAR"),
                    new Nl2sqlSqlItem.Column("AM", null, "INTEGER", "INTEGER")));
            sink.accept(List.of(
                    new Object[] {"=HYPERLINK(\"http://x\")", -10},
                    new Object[] {"+1+1", "-10"},
                    new Object[] {"@SUM(A1)", null},
                    new Object[] {"-cmd|' /C calc'!A0", 3.5},
                    new Object[] {"a,b", 7}));
        };
        when(rows.allRows(eq("wf"), eq(0), any(Runnable.class))).thenReturn(stream);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        new Nl2sqlRowsFileService(rows).file("wf", 0, Nl2sqlRowsFileService.CSV).body().writeTo(out);

        assertThat(out.toString(StandardCharsets.UTF_8)).isEqualTo("﻿'=이름,AM\r\n"
                + "\"'=HYPERLINK(\"\"http://x\"\")\",-10\r\n"
                + "'+1+1,-10\r\n"
                + "'@SUM(A1),\r\n"
                + "'-cmd|' /C calc'!A0,3.5\r\n"
                + "\"a,b\",7\r\n");
    }
}
