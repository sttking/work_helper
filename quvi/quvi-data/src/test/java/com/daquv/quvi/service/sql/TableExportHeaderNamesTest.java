package com.daquv.quvi.service.sql;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 화면이 헤더를 라벨로 보이고 있으면 내려받은 파일의 머리글도 그 라벨이고,
 * 라벨이 없는 컬럼은 컬럼명 그대로 남는다. 바뀌는 것은 머리글뿐이고 값 줄은 그대로다.
 */
@DisplayName("내려받은 파일의 머리글은 화면이 보낸 이름을 따른다")
class TableExportHeaderNamesTest {

    private static final List<ColumnHeader> COLUMNS = List.of(
            new ColumnHeader("CUST_NM", ColumnType.VARCHAR),
            new ColumnHeader("AM_BAL", ColumnType.INTEGER),
            new ColumnHeader("REG_DT", ColumnType.VARCHAR));
    private static final Map<String, String> LABELS = Map.of("CUST_NM", "고객명", "AM_BAL", "잔액", "REG_DT", " ");

    @Test
    @DisplayName("CSV — 라벨이 있는 컬럼만 바뀐다")
    void csvHeaderFollowsLabels() throws Exception {
        TableExportWriter writer = TableExportWriter.of("csv", "t", LABELS);
        writer.onHeader(COLUMNS);
        writer.onBatch(List.<Object[]>of(new Object[]{"홍길동", 100, "2026-10-01"}));

        String csv = new String(writer.finish(), StandardCharsets.UTF_8);

        assertThat(csv).isEqualTo("﻿고객명,잔액,REG_DT\r\n홍길동,100,2026-10-01\r\n");
    }

    @Test
    @DisplayName("xlsx — 라벨이 있는 컬럼만 바뀐다")
    void xlsxHeaderFollowsLabels() throws Exception {
        TableExportWriter writer = TableExportWriter.of("xlsx", "t", LABELS);
        writer.onHeader(COLUMNS);

        try (XSSFWorkbook book = new XSSFWorkbook(new ByteArrayInputStream(writer.finish()))) {
            Row header = book.getSheetAt(0).getRow(0);
            assertThat(List.of(header.getCell(0).getStringCellValue(), header.getCell(1).getStringCellValue(),
                    header.getCell(2).getStringCellValue())).containsExactly("고객명", "잔액", "REG_DT");
        }
    }

    @Test
    @DisplayName("이름을 안 보내면 컬럼명 그대로다")
    void noLabelsKeepsColumnNames() throws Exception {
        TableExportWriter writer = TableExportWriter.of("csv", "t", null);
        writer.onHeader(COLUMNS);

        assertThat(new String(writer.finish(), StandardCharsets.UTF_8)).isEqualTo("﻿CUST_NM,AM_BAL,REG_DT\r\n");
    }
}
