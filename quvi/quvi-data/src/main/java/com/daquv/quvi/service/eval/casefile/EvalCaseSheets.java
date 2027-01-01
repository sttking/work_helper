package com.daquv.quvi.service.eval.casefile;

import com.daquv.quvi.fileextract.ZipBombGuard;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.util.CsvText;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Eval Case 파일의 표 읽기·쓰기 — xlsx/xls/csv. 열 뜻은 {@link EvalCaseSheetFormat} 이 정한다. */
@Slf4j
public final class EvalCaseSheets {

    // 엑셀은 =·+·-·@·탭·CR 로 시작하는 CSV 셀을 수식으로 실행한다(=HYPERLINK·DDE) — 반출은 앞에 ' 를 붙이고 반입은 하나 걷는다.
    // 이미 ' 로 시작하는 값도 그 뒤가 수식 문자면 하나 더 붙여, 걷기가 원래 값을 정확히 돌려준다.
    private static final Pattern NEEDS_FORMULA_GUARD = Pattern.compile("^'*[=+\\-@\t\r].*", Pattern.DOTALL);
    private static final Pattern FORMULA_GUARDED = Pattern.compile("^'+[=+\\-@\t\r].*", Pattern.DOTALL);

    private EvalCaseSheets() {}

    /** @param number 파일에서 사람이 보는 행 번호(1행이 헤더). 엑셀은 시트 행, CSV 는 레코드 순번이다. */
    public record SheetRow(int number, List<String> cells) {}

    /** 0행(헤더 후보)과 그 아래 행. 셀은 앞뒤 공백을 걷은 문자열이다. */
    public record Table(List<String> header, List<SheetRow> rows) {}

    /**
     * 워크북 자체를 열지 못했다 — 행·열 얘기가 아니다. 열기 실패는 거의 전부 "문서 암호 / 문서보안(DRM)" 이다.
     * 문장은 원인까지만 말하고 해법은 넣지 않는다 — 다른 포맷을 권해도 DRM 정책이 확장자를 안 가리는 배포에선 헛걸음이다.
     */
    public static BusinessException unreadableWorkbook() {
        return new BusinessException(ExceptionMessage.INVALID_INPUT,
                "엑셀 파일을 열 수 없습니다. 문서 암호나 문서보안(DRM)이 걸린 파일일 수 있습니다.");
    }

    /**
     * 확장자로 xlsx/xls/csv 를 가려 읽는다. 열지 못하면 {@link #unreadableWorkbook()} 이고, RuntimeException 을
     * 그대로 흘리지 않는다.
     *
     * @throws BusinessException 파일명이 없거나 지원하지 않는 확장자, 워크북을 열 수 없음
     * @throws IOException CSV 인코딩을 읽을 수 없음
     */
    public static Table read(String filename, byte[] bytes) throws IOException {
        if (filename == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "파일명을 확인할 수 없습니다.");
        }
        String lower = filename.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".csv")) {
            return readCsv(bytes);
        }
        if (lower.endsWith(".xlsx") || lower.endsWith(".xls")) {
            return readWorkbook(bytes, filename);
        }
        throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                "지원하지 않는 파일 형식입니다. (.xlsx, .xls, .csv, .json만 가능)");
    }

    private static Table readWorkbook(byte[] bytes, String filename) throws IOException {
        try (Workbook workbook = open(bytes, filename)) {
            Sheet sheet = workbook.getSheetAt(0);
            List<String> header = List.of();
            Row headerRow = sheet.getRow(0);
            if (headerRow != null) {
                header = new ArrayList<>();
                for (int c = 0; c < headerRow.getLastCellNum(); c++) {
                    header.add(cellText(headerRow.getCell(c)));
                }
            }
            List<SheetRow> rows = new ArrayList<>();
            for (int i = 1; i <= sheet.getLastRowNum(); i++) {
                Row row = sheet.getRow(i);
                if (row == null) continue;
                List<String> cells = new ArrayList<>();
                int lastCell = Math.max(row.getLastCellNum(), 2);
                for (int c = 0; c < lastCell; c++) {
                    cells.add(cellText(row.getCell(c)).trim());
                }
                rows.add(new SheetRow(i + 1, cells));
            }
            return new Table(header, rows);
        }
    }

    /**
     * 계약: 열지 못하면 {@link #unreadableWorkbook()} 이다. {@code WorkbookFactory} 인 이유는 xlsx(XSSF)·xls(HSSF)
     * 를 모두 열기 위해서다 — {@code XSSFWorkbook} 직결은 xls 를 무조건 깨뜨렸다.
     */
    private static Workbook open(byte[] bytes, String filename) {
        ZipBombGuard.apply();
        try {
            return WorkbookFactory.create(new ByteArrayInputStream(bytes));
        } catch (IOException | RuntimeException e) {
            log.warn("workbook open failed: name={} type={} msg={}",
                    filename, e.getClass().getSimpleName(), e.getMessage());
            throw unreadableWorkbook();
        }
    }

    /**
     * 숫자 셀은 값 그대로 읽는다(소수가 없으면 {@code 3}, 있으면 {@code 0.05}) — 같은 값이 CSV·JSON 에서 읽히는 문자열과
     * 같아야 한다. 정수로 끊으면 엑셀에서 친 {@code tolerance 0.05} 가 {@code 0} 으로 조용히 저장된다.
     */
    private static String cellText(Cell cell) {
        if (cell == null) return "";
        // 수식 셀은 엑셀이 보여 주는 값(저장된 계산 결과)을 읽는다 — 수식 원문을 읽으면 아무도 치지 않은 질문·Gold SQL 이 경고 없이 저장된다.
        CellType type = cell.getCellType() == CellType.FORMULA ? cell.getCachedFormulaResultType() : cell.getCellType();
        switch (type) {
            case STRING: return cell.getStringCellValue();
            case NUMERIC: return BigDecimal.valueOf(cell.getNumericCellValue()).stripTrailingZeros().toPlainString();
            case BOOLEAN: return String.valueOf(cell.getBooleanCellValue());
            default: return "";
        }
    }

    private static Table readCsv(byte[] bytes) throws IOException {
        List<List<String>> all = parseCsv(CsvText.decode(bytes));
        List<String> header = all.isEmpty() ? List.of() : all.get(0);
        List<SheetRow> rows = new ArrayList<>();
        for (int i = 1; i < all.size(); i++) {
            List<String> raw = all.get(i);
            if (raw.stream().allMatch(String::isEmpty)) continue;
            List<String> cells = new ArrayList<>(raw.size());
            for (String cell : raw) cells.add(unguardFormula(cell).trim());
            rows.add(new SheetRow(i + 1, cells));
        }
        return new Table(header, rows);
    }

    /** RFC 4180 — 따옴표 안의 쉼표·개행·{@code ""} 를 처리한다. */
    static List<List<String>> parseCsv(String text) {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        int n = text.length();
        for (int i = 0; i < n; i++) {
            char c = text.charAt(i);
            if (quoted) {
                if (c != '"') {
                    field.append(c);
                } else if (i + 1 < n && text.charAt(i + 1) == '"') {
                    field.append('"');
                    i++;
                } else {
                    quoted = false;
                }
            } else if (c == '"' && field.length() == 0) {
                // 셀 맨 앞의 따옴표만 인용을 연다 — 셀 중간의 따옴표는 글자 그대로다(엑셀·CsvRows 와 같다).
                quoted = true;
            } else if (c == ',') {
                row.add(field.toString());
                field.setLength(0);
            } else if (c == '\r' || c == '\n') {
                if (c == '\r' && i + 1 < n && text.charAt(i + 1) == '\n') i++;
                row.add(field.toString());
                field.setLength(0);
                rows.add(row);
                row = new ArrayList<>();
            } else {
                field.append(c);
            }
        }
        if (field.length() > 0 || !row.isEmpty()) {
            row.add(field.toString());
            rows.add(row);
        }
        return rows;
    }

    /** 0행에 headers, 이후 각 row 를 문자열 셀로 쓴다. */
    public static byte[] writeXlsx(String sheetName, List<String> headers, List<List<String>> rows)
            throws IOException {
        try (Workbook workbook = new XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet((sheetName == null || sheetName.isBlank()) ? "Sheet1" : sheetName);
            int r = 0;
            Row header = sheet.createRow(r++);
            for (int c = 0; c < headers.size(); c++) {
                header.createCell(c).setCellValue(headers.get(c) == null ? "" : headers.get(c));
            }
            for (List<String> rowVals : rows) {
                Row row = sheet.createRow(r++);
                for (int c = 0; c < rowVals.size(); c++) {
                    String v = rowVals.get(c);
                    row.createCell(c).setCellValue(v == null ? "" : v);
                }
            }
            workbook.write(out);
            return out.toByteArray();
        }
    }

    /** UTF-8 BOM + RFC 4180 quoting — BOM 이 있어야 엑셀이 CSV 를 열 때 한글이 깨지지 않는다. */
    public static byte[] writeCsv(List<String> headers, List<List<String>> rows) {
        StringBuilder sb = new StringBuilder();
        sb.append((char) 0xFEFF);
        appendCsvRow(sb, headers);
        for (List<String> row : rows) {
            appendCsvRow(sb, row);
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void appendCsvRow(StringBuilder sb, List<String> cells) {
        for (int c = 0; c < cells.size(); c++) {
            if (c > 0) sb.append(',');
            String val = cells.get(c) == null ? "" : guardFormula(cells.get(c));
            if (val.contains(",") || val.contains("\"") || val.contains("\n") || val.contains("\r")) {
                sb.append('"').append(val.replace("\"", "\"\"")).append('"');
            } else {
                sb.append(val);
            }
        }
        sb.append("\r\n");
    }

    private static String guardFormula(String val) {
        return NEEDS_FORMULA_GUARD.matcher(val).matches() ? "'" + val : val;
    }

    private static String unguardFormula(String val) {
        return FORMULA_GUARDED.matcher(val).matches() ? val.substring(1) : val;
    }
}
