package com.daquv.quvi.service.workspace;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;

import com.daquv.quvi.service.sql.TableExportWriter;

/**
 * agent 가 넘긴 표 → xlsx 바이트. 셀은 글자가 기본이고 {@code numberColumns} 로 고른 열만 숫자 셀이다 — 값을 보고
 * 숫자를 짐작하면 {@code "001"} 같은 코드가 앞의 0 을, 긴 계좌번호가 자릿수를 잃는다(Excel 은 15자리에서 자른다).
 * 고른 열의 값이 숫자로 읽히지 않거나 정수부가 15자리를 넘으면 그 셀만 글자로 둔다.
 */
public final class WorkspaceXlsxWriter {

    public record SheetData(String name, List<String> columns, List<List<Object>> rows, List<String> numberColumns) {}

    private WorkspaceXlsxWriter() {}

    public static byte[] write(List<SheetData> sheets) throws IOException {
        if (sheets == null || sheets.isEmpty()) {
            throw new IllegalArgumentException("sheets is empty — give at least one sheet");
        }
        SXSSFWorkbook workbook = new SXSSFWorkbook(200);
        try {
            Font bold = workbook.createFont();
            bold.setBold(true);
            CellStyle headerStyle = workbook.createCellStyle();
            headerStyle.setFont(bold);
            Set<String> used = new HashSet<>();
            for (int i = 0; i < sheets.size(); i++) {
                SheetData data = sheets.get(i);
                Sheet sheet = workbook.createSheet(uniqueSheetName(data.name(), i, used));
                int r = 0;
                List<String> columns = data.columns() == null ? List.of() : data.columns();
                if (!columns.isEmpty()) {
                    Row header = sheet.createRow(r++);
                    for (int c = 0; c < columns.size(); c++) {
                        Cell cell = header.createCell(c);
                        TableExportWriter.Xlsx.setText(cell, columns.get(c) == null ? "" : columns.get(c));
                        cell.setCellStyle(headerStyle);
                    }
                    sheet.createFreezePane(0, 1);
                }
                Set<Integer> numeric = new HashSet<>();
                if (data.numberColumns() != null) {
                    for (String col : data.numberColumns()) {
                        int idx = columns.indexOf(col);
                        if (idx < 0) {
                            throw new IllegalArgumentException("numberColumns has '" + col + "', which is not in columns of sheet " + (i + 1));
                        }
                        numeric.add(idx);
                    }
                }
                if (data.rows() != null) {
                    for (List<Object> values : data.rows()) {
                        Row row = sheet.createRow(r++);
                        if (values == null) continue;
                        for (int c = 0; c < values.size(); c++) {
                            setCell(row, c, values.get(c), numeric.contains(c));
                        }
                    }
                }
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream(1 << 14);
            workbook.write(out);
            return out.toByteArray();
        } finally {
            // close() 는 부르지 않는다 — 패키지를 한 번 더 저장한다(TableExportWriter.Xlsx 와 같은 함정).
            workbook.dispose();
        }
    }

    private static void setCell(Row row, int c, Object value, boolean numeric) {
        String text = value == null ? "" : String.valueOf(value);
        if (text.isEmpty()) return;   // 빈 셀 = 값 없음
        Cell cell = row.createCell(c);
        if (numeric) {
            try {
                TableExportWriter.Xlsx.setNumber(cell, new BigDecimal(text.strip().replace(",", "")));
                return;
            } catch (NumberFormatException ignored) {
                // 숫자로 읽히지 않는 값(예: "-", "N/A")은 글자로 둔다
            }
        }
        TableExportWriter.Xlsx.setText(cell, text);
    }

    /** Excel 시트명 제약: 31자 이하, {@code []:*?/\} 불가, 앞뒤 {@code '} 불가, 빈 이름 불가, 통합문서 안에서 대소문자 무시 유일. */
    private static String uniqueSheetName(String name, int index, Set<String> used) {
        String cleaned = TableExportWriter.Xlsx.cleanSheetName(name, "Sheet" + (index + 1), 31);
        String candidate = cleaned;
        for (int n = 2; used.contains(candidate.toLowerCase(Locale.ROOT)); n++) {
            String suffix = " (" + n + ")";
            candidate = (cleaned.length() + suffix.length() > 31 ? cleaned.substring(0, 31 - suffix.length()) : cleaned) + suffix;
        }
        used.add(candidate.toLowerCase(Locale.ROOT));
        return candidate;
    }
}
