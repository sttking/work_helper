package com.daquv.quvi.service.sql;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.service.workspace.WorkspaceXlsxWriter;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — xlsx 파일은 숫자의 정수부 자릿수를 바꾸지 않는다: 정수부가 Excel 의 15자리를 넘는 값은 글자 셀로
 * 자릿수 그대로 남고(같은 항목의 CSV 와 같은 글자), 그 밖의 숫자는 합계·정렬되는 숫자 셀이다.
 */
@DisplayName("xlsx 는 15자리 넘는 숫자의 자릿수를 잃지 않는다")
class TableExportXlsxDigitsTest {

    @Test
    @DisplayName("rows.xlsx — 긴 정수는 글자 셀, 나머지는 숫자 셀")
    void exportKeepsLongIntegerDigits() throws Exception {
        TableExportWriter writer = TableExportWriter.of("xlsx", "t");
        writer.onHeader(List.of(new ColumnHeader("V", ColumnType.VARCHAR)));
        writer.onBatch(List.of(
                new Object[]{9007199254740993L},
                new Object[]{new BigInteger("123456789012345678901")},
                new Object[]{new BigDecimal("1234567890123456789.25")},
                new Object[]{123456789012345L},
                new Object[]{new BigDecimal("3.33333333333333333333")},
                new Object[]{new BigDecimal("1E+20")},
                new Object[]{12.5d}));

        try (XSSFWorkbook book = new XSSFWorkbook(new ByteArrayInputStream(writer.finish()))) {
            var sheet = book.getSheetAt(0);
            assertText(sheet.getRow(1), "9007199254740993");
            assertText(sheet.getRow(2), "123456789012345678901");
            assertText(sheet.getRow(3), "1234567890123456789.25");
            assertNumber(sheet.getRow(4), 123456789012345d);
            assertNumber(sheet.getRow(5), 3.3333333333333335d);
            assertNumber(sheet.getRow(6), 1e20);
            assertNumber(sheet.getRow(7), 12.5d);
        }
    }

    @Test
    @DisplayName("WriteFile·SaveResultToFile 의 xlsx — 숫자 열로 고른 긴 계좌번호도 자릿수 그대로")
    void workspaceXlsxKeepsLongIntegerDigits() throws Exception {
        byte[] bytes = WorkspaceXlsxWriter.write(List.of(new WorkspaceXlsxWriter.SheetData("s", List.of("acct", "amt"),
                List.of(List.of("12345678901234567", "1,234.5")), List.of("acct", "amt"))));

        try (XSSFWorkbook book = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            Row row = book.getSheetAt(0).getRow(1);
            assertText(row, "12345678901234567");
            Cell amt = row.getCell(1);
            assertThat(amt.getCellType()).isEqualTo(CellType.NUMERIC);
            assertThat(amt.getNumericCellValue()).isEqualTo(1234.5d);
        }
    }

    private static void assertText(Row row, String expected) {
        Cell cell = row.getCell(0);
        assertThat(cell.getCellType()).isEqualTo(CellType.STRING);
        assertThat(cell.getStringCellValue()).isEqualTo(expected);
    }

    private static void assertNumber(Row row, double expected) {
        Cell cell = row.getCell(0);
        assertThat(cell.getCellType()).isEqualTo(CellType.NUMERIC);
        assertThat(cell.getNumericCellValue()).isEqualTo(expected);
    }
}
