package com.daquv.quvi.service.sql;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 항목의 행을 내려받는 xlsx 는 행을 끊지 않는다: 시트 행 한도를 넘는 행은 머리줄을 다시 쓴 다음
 * 시트로 이어져, 파일에 받은 행이 순서대로 전부 있다.
 *
 * Rule: NR-C18
 */
@DisplayName("xlsx 는 시트 행 한도를 넘는 행을 다음 시트로 잇는다")
class TableExportXlsxSheetRolloverTest {

    @Test
    @DisplayName("한도 3행(머리줄 포함)에 5행 — 시트 3장, 각 시트 첫 줄이 머리줄, 행은 순서대로 전부")
    void rowsPastSheetLimitContinueOnNextSheet() throws Exception {
        TableExportWriter writer = new TableExportWriter.Xlsx("wf-0", Map.of(), 3);
        writer.onHeader(List.of(new ColumnHeader("N", ColumnType.INTEGER)));
        writer.onBatch(List.of(new Object[] {1}, new Object[] {2}, new Object[] {3}));
        writer.onBatch(List.of(new Object[] {4}, new Object[] {5}));

        try (XSSFWorkbook book = new XSSFWorkbook(new ByteArrayInputStream(writer.finish()))) {
            assertThat(book.getNumberOfSheets()).isEqualTo(3);
            assertThat(book.getSheetName(0)).isEqualTo("wf-0");
            assertThat(book.getSheetName(1)).isEqualTo("wf-0 (2)");
            List<Double> values = new ArrayList<>();
            for (int s = 0; s < book.getNumberOfSheets(); s++) {
                Sheet sheet = book.getSheetAt(s);
                assertThat(sheet.getRow(0).getCell(0).getStringCellValue()).isEqualTo("N");
                for (int r = 1; r <= sheet.getLastRowNum(); r++) {
                    values.add(sheet.getRow(r).getCell(0).getNumericCellValue());
                }
            }
            assertThat(values).containsExactly(1d, 2d, 3d, 4d, 5d);
        }
    }

    @Test
    @DisplayName("31자 시트명도 이어지는 시트 이름이 한도 안에서 서로 다르다")
    void continuedSheetNamesStayWithinLimit() throws Exception {
        String name = "a".repeat(40);
        TableExportWriter writer = new TableExportWriter.Xlsx(name, Map.of(), 2);
        writer.onHeader(List.of(new ColumnHeader("N", ColumnType.INTEGER)));
        writer.onBatch(List.of(new Object[] {1}, new Object[] {2}));

        try (XSSFWorkbook book = new XSSFWorkbook(new ByteArrayInputStream(writer.finish()))) {
            assertThat(book.getSheetName(0)).isEqualTo("a".repeat(31));
            assertThat(book.getSheetName(1)).isEqualTo("a".repeat(27) + " (2)");
        }
    }

    @Test
    @DisplayName("앞이나 끝이 ' 인 시트명(31자 경계 포함)도 통합문서가 열리고, 이어지는 시트도 같다")
    void apostropheAtEitherEndOfSheetNameStillOpens() throws Exception {
        // incident: caller-chosen workflowId 가 ' 로 시작하거나 31번째 글자가 ' 이면 createSheet 가 던져 xlsx 내려받기가 깨졌다
        List<String> names = new ArrayList<>();
        for (String name : List.of("'24", "Q1'", "x".repeat(30) + "'y")) {
            TableExportWriter writer = new TableExportWriter.Xlsx(name, Map.of(), 2);
            writer.onHeader(List.of(new ColumnHeader("N", ColumnType.INTEGER)));
            writer.onBatch(List.of(new Object[] {1}, new Object[] {2}));
            try (XSSFWorkbook book = new XSSFWorkbook(new ByteArrayInputStream(writer.finish()))) {
                for (int s = 0; s < book.getNumberOfSheets(); s++) names.add(book.getSheetName(s));
            }
        }
        assertThat(names).containsExactly("_24", "_24 (2)", "Q1_", "Q1_ (2)", "x".repeat(30) + "_", "x".repeat(27) + " (2)");
    }
}
