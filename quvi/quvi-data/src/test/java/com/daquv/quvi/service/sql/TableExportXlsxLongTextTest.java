package com.daquv.quvi.service.sql;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.service.workspace.WorkspaceXlsxWriter;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — Excel 셀 글자 한도(32,767자)를 넘는 값이 있으면 xlsx 내려받기가 응답 도중 예외로 깨졌다.
 * 한도를 넘는 글자는 표지를 달아 잘리고, 한도 안의 글자는 그대로 남는다.
 */
@DisplayName("xlsx 는 셀 글자 한도를 넘는 값을 잘라 쓴다")
class TableExportXlsxLongTextTest {

    private static final int LIMIT = 32_767;

    @Test
    @DisplayName("rows.xlsx — 40,000자 값은 한도에서 표지와 함께 잘리고, 한도 길이 값은 그대로")
    void exportTruncatesLongText() throws Exception {
        TableExportWriter writer = TableExportWriter.of("xlsx", "t");
        writer.onHeader(List.of(new ColumnHeader("V", ColumnType.VARCHAR)));
        writer.onBatch(List.of(new Object[]{"a".repeat(40_000)}, new Object[]{"b".repeat(LIMIT)}));

        try (XSSFWorkbook book = new XSSFWorkbook(new ByteArrayInputStream(writer.finish()))) {
            var sheet = book.getSheetAt(0);
            String cut = sheet.getRow(1).getCell(0).getStringCellValue();
            assertThat(cut).hasSize(LIMIT).endsWith("… (잘림)").startsWith("aaa");
            assertThat(sheet.getRow(2).getCell(0).getStringCellValue()).isEqualTo("b".repeat(LIMIT));
        }
    }

    @Test
    @DisplayName("서로게이트 쌍이 한도에 걸려도 반쪽 글자를 남기지 않는다")
    void truncationKeepsSurrogatePairsWhole() throws Exception {
        String emoji = "😀";
        TableExportWriter writer = TableExportWriter.of("xlsx", "t");
        writer.onHeader(List.of(new ColumnHeader("V", ColumnType.VARCHAR)));
        writer.onBatch(List.<Object[]>of(new Object[]{emoji.repeat(20_000)}));

        try (XSSFWorkbook book = new XSSFWorkbook(new ByteArrayInputStream(writer.finish()))) {
            String cut = book.getSheetAt(0).getRow(1).getCell(0).getStringCellValue();
            assertThat(cut.length()).isLessThanOrEqualTo(LIMIT);
            assertThat(cut).endsWith("… (잘림)");
            assertThat(Character.isHighSurrogate(cut.charAt(cut.length() - "… (잘림)".length() - 1))).isFalse();
        }
    }

    @Test
    @DisplayName("WriteFile·SaveResultToFile 의 xlsx — 긴 값과 긴 머리글도 예외 없이 잘려 쓰인다")
    void workspaceXlsxTruncatesLongText() throws Exception {
        byte[] bytes = WorkspaceXlsxWriter.write(List.of(new WorkspaceXlsxWriter.SheetData("s",
                List.of("h".repeat(40_000), "note"), List.of(List.of("x", "y".repeat(40_000))), List.of())));

        try (XSSFWorkbook book = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            var sheet = book.getSheetAt(0);
            assertThat(sheet.getRow(0).getCell(0).getStringCellValue()).hasSize(LIMIT).endsWith("… (잘림)");
            assertThat(sheet.getRow(1).getCell(1).getStringCellValue()).hasSize(LIMIT).endsWith("… (잘림)");
        }
    }
}
