package com.daquv.quvi.service.sql;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.util.FormulaGuard;
import org.apache.poi.ss.SpreadsheetVersion;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 테이블 export 파일 포맷. 행을 받는 즉시 써 내려가고, 마지막에 완성된 바이트를 넘긴다.
 *
 * <p>CSV/xlsx 구현이 한 파일에 있는 이유: 두 포맷이 같은 값 변환 규칙(NULL·숫자·바이너리 표기)을
 * 공유해야 하는데, 떨어뜨려 두면 한쪽만 고쳐져 같은 데이터가 포맷에 따라 달리 나온다.
 *
 * <p>받는 값은 드라이버가 준 원본이다(정규화 전) — 파일에서는 숫자가 숫자 셀이어야 하고(Excel
 * 합계·정렬) 그 판단을 여기서 원본 타입을 보고 한다. 미리보기 경로가 값을 문자열로 정규화하는 것과
 * 반대 방향이니, 값을 미리 손질해서 넘기지 말 것.
 */
public interface TableExportWriter extends SqlExecutor.RowBatchHandler {

    /** 지금까지 쓴 내용을 완성해 바이트로 반환한다. 이후 더 쓸 수 없다. */
    byte[] finish();

    /** {@link #finish()} 의 흘리는 쪽 — 완성본을 힙에 한 벌 더 들지 않고 {@code out} 에 바로 쓴다. 이후 더 쓸 수 없다. */
    default void finish(OutputStream out) throws IOException {
        out.write(finish());
    }

    /**
     * 완성하지 못하고 버릴 때 호출한다(조회 실패 등). 임시 파일을 쓰는 구현이 있어서 필요하다 —
     * 빠뜨리면 export 가 실패할 때마다 디스크에 파일이 쌓인다.
     */
    default void discard() {
    }

    String contentType();

    /** 파일 확장자(점 없음). */
    String extension();

    /** @param format null 이면 {@code "csv"}. {@code "excel"} 은 {@code "xlsx"} 의 별칭. */
    static TableExportWriter of(String format, String sheetName) {
        return of(format, sheetName, null);
    }

    /**
     * @param headerNames 컬럼명 → 헤더 줄에 쓸 이름(null 허용). 바뀌는 것은 헤더 글자뿐이다 — Masking 은
     *        이 writer 바깥에서 컬럼명으로 판정하므로, 이름을 바꾸는 일을 writer 보다 앞에 끼우면 안 된다.
     */
    static TableExportWriter of(String format, String sheetName, Map<String, String> headerNames) {
        String normalized = format == null ? "csv" : format.trim().toLowerCase(Locale.ROOT);
        Map<String, String> names = headerNames == null ? Map.of() : headerNames;
        return switch (normalized) {
            case "csv" -> new Csv(names);
            case "xlsx", "excel" -> new Xlsx(sheetName, names, SpreadsheetVersion.EXCEL2007.getMaxRows());
            default -> throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "지원하지 않는 파일 형식입니다: " + format);
        };
    }

    /**
     * Excel 이 UTF-8 로 열도록 BOM 을 앞에 둔다 — BOM 이 없으면 Windows Excel 이 로컬 인코딩으로 읽어
     * 한글이 깨진 채 열린다. 줄바꿈도 같은 이유로 CRLF.
     *
     * <p>쓴 줄은 임시 파일로 내린다 — 내려받기는 행 상한까지가 한 파일이라 힙에 모으면 그만큼을 응답이 끝날 때까지
     * 쥔다. 임시 파일은 {@code finish}·{@code discard} 가 지운다.
     */
    final class Csv implements TableExportWriter {

        private final Path file;
        private final OutputStream out;
        private final Map<String, String> headerNames;

        private Csv(Map<String, String> headerNames) {
            this.headerNames = headerNames;
            try {
                this.file = Files.createTempFile("quvi-export-", ".csv");
                this.out = new BufferedOutputStream(Files.newOutputStream(file), 1 << 16);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            write("\uFEFF");
        }

        @Override
        public void onHeader(List<ColumnHeader> columns) {
            writeRow(columns.stream().map(c -> headerName(c, headerNames)).toArray());
        }

        @Override
        public void onBatch(List<Object[]> batch) {
            for (Object[] values : batch) {
                writeRow(values);
            }
        }

        private void writeRow(Object[] values) {
            write(line(values));
        }

        /** 한 줄(CRLF 끝) — 행을 흘려 쓰는 쪽이 {@link #finish()} 의 한 벌 버퍼 없이 같은 칸 규칙을 쓰도록 연다. */
        public static String line(Object[] values) {
            StringBuilder line = new StringBuilder();
            for (int i = 0; i < values.length; i++) {
                if (i > 0) line.append(',');
                line.append(quoteIfNeeded(neutralized(values[i])));
            }
            return line.append("\r\n").toString();
        }

        @Override
        public byte[] finish() {
            try {
                out.close();
                return Files.readAllBytes(file);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            } finally {
                discard();
            }
        }

        @Override
        public void finish(OutputStream target) throws IOException {
            try {
                out.close();
                Files.copy(file, target);
            } finally {
                discard();
            }
        }

        @Override
        public void discard() {
            try {
                out.close();
            } catch (IOException ignored) {
                // 지우는 길이다 — 닫다 실패해도 파일은 지운다.
            }
            try {
                Files.deleteIfExists(file);
            } catch (IOException e) {
                // 던지면 discard 를 부른 쪽의 원래 예외를 덮는다.
                file.toFile().deleteOnExit();
            }
        }

        @Override
        public String contentType() {
            return "text/csv; charset=UTF-8";
        }

        @Override
        public String extension() {
            return "csv";
        }

        private void write(String s) {
            try {
                out.write(s.getBytes(StandardCharsets.UTF_8));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        /**
         * Excel 은 {@code = + - @} 나 탭·CR 로 시작하는 칸을 수식으로 실행한다 — DB 의 글자가 받은 사람의 PC 에서
         * 돌지 않게 앞에 {@code '} 를 붙인다. 숫자로 읽히는 글자({@code -10})는 그대로 둔다 — 붙이면 음수가 글자가 된다.
         */
        private static String neutralized(Object value) {
            String s = text(value);
            if (s.isEmpty() || value instanceof Number || value instanceof Boolean) return s;
            return FormulaGuard.guarded(s);
        }

        /** 구분자·인용부호·줄바꿈이 있을 때만 감싼다 — 전부 감싸면 숫자 열이 Excel 에서 문자열이 된다. */
        private static String quoteIfNeeded(String value) {
            if (value.isEmpty()) return value;
            boolean needs = value.indexOf(',') >= 0 || value.indexOf('"') >= 0
                    || value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0;
            if (!needs) return value;
            return '"' + value.replace("\"", "\"\"") + '"';
        }
    }

    /**
     * SXSSF(스트리밍) 로 쓴다 — 일반 XSSF 는 워크북 전체를 힙에 들고 있어 행 수가 커지면 그대로 OOM 이다.
     * 창(window) 밖 행은 POI 가 임시 파일로 내리므로 {@code dispose()} 로 정리해야 한다.
     *
     * <p>시트 행 한도에 닿으면 머리줄을 다시 쓴 다음 시트로 잇는다 — 행을 끊지 않는다.
     */
    final class Xlsx implements TableExportWriter {

        /** 메모리에 유지하는 행 수. */
        private static final int ROW_WINDOW = 200;
        private static final int MAX_EXCEL_DIGITS = 15;
        private static final int MAX_CELL_CHARS = SpreadsheetVersion.EXCEL2007.getMaxTextLength();
        private static final String TRUNCATED_MARK = "… (잘림)";

        private final SXSSFWorkbook workbook = new SXSSFWorkbook(ROW_WINDOW);
        private final CellStyle headerStyle;
        private final Map<String, String> headerNames;
        private final String sheetName;
        private final int sheetRows;
        private Sheet sheet;
        private List<ColumnHeader> header;
        private int rowIndex;

        // package 범위는 시험이 sheetRows 를 작게 잡으려고 연다 — Excel 한도보다 크게 주면 createRow 가 터져
        // 반쯤 쓴 응답이 깨진 파일이 된다.
        Xlsx(String sheetName, Map<String, String> headerNames, int sheetRows) {
            this.headerNames = headerNames;
            this.sheetName = sheetName;
            this.sheetRows = sheetRows;
            this.sheet = workbook.createSheet(safeSheetName(sheetName, ""));
            Font bold = workbook.createFont();
            bold.setBold(true);
            this.headerStyle = workbook.createCellStyle();
            this.headerStyle.setFont(bold);
        }

        @Override
        public void onHeader(List<ColumnHeader> columns) {
            header = columns;
            writeHeader();
        }

        private void writeHeader() {
            Row row = sheet.createRow(rowIndex++);
            for (int i = 0; i < header.size(); i++) {
                Cell cell = row.createCell(i);
                setText(cell, headerName(header.get(i), headerNames));
                cell.setCellStyle(headerStyle);
            }
            sheet.createFreezePane(0, 1);
        }

        private void nextSheet() {
            sheet = workbook.createSheet(safeSheetName(sheetName, " (" + (workbook.getNumberOfSheets() + 1) + ")"));
            rowIndex = 0;
            if (header != null) {
                writeHeader();
            }
        }

        @Override
        public void onBatch(List<Object[]> batch) {
            for (Object[] values : batch) {
                writeRow(values);
            }
        }

        private void writeRow(Object[] values) {
            if (rowIndex >= sheetRows) {
                nextSheet();
            }
            Row row = sheet.createRow(rowIndex++);
            for (int i = 0; i < values.length; i++) {
                Object value = values[i];
                if (value == null) continue;   // 빈 셀 = NULL. "NULL" 문자열을 넣으면 값과 구분이 안 된다.
                Cell cell = row.createCell(i);
                // 숫자는 숫자 셀로 넣는다 — 문자열로 넣으면 Excel 에서 합계·정렬이 안 된다.
                if (value instanceof BigDecimal decimal) {
                    setNumber(cell, decimal);
                } else if (value instanceof BigInteger integer) {
                    setNumber(cell, new BigDecimal(integer));
                } else if (value instanceof Long l) {
                    setNumber(cell, BigDecimal.valueOf(l));
                } else if (value instanceof Number number) {
                    cell.setCellValue(number.doubleValue());   // Double·Float·Integer 등 — double 로 잃는 자리가 없다
                } else if (value instanceof Boolean bool) {
                    cell.setCellValue(bool);
                } else {
                    setText(cell, text(value));
                }
            }
        }

        /**
         * 숫자 셀은 double 이고 Excel 은 15자리까지만 다룬다 — 정수부가 15자리를 넘는 값(BIGINT 키·계좌번호)은 숫자 셀로
         * 넣으면 자릿수가 조용히 바뀌므로 글자 셀로 둔다. 정수부가 들어가면 숫자 셀이다: 소수부 끝자리가 반올림되는 대신
         * AVG·비율 같은 긴 소수 열이 Excel 에서 합계·정렬된다.
         */
        public static void setNumber(Cell cell, BigDecimal exact) {
            BigDecimal v = exact.stripTrailingZeros();
            if (v.precision() <= MAX_EXCEL_DIGITS || v.precision() - v.scale() <= MAX_EXCEL_DIGITS) {
                cell.setCellValue(exact.doubleValue());
            } else {
                setText(cell, exact.toPlainString());
            }
        }

        /**
         * 글자 셀 — Excel 셀은 32,767자까지다. POI 는 넘으면 예외를 던지는데 내려받기는 응답을 시작한 뒤에 쓰므로
         * 어느 셀 때문인지 모른 채 파일이 깨진다. CSV 는 한도가 없어 같은 값이 내려가니, 넘는 글자는 표지를 달아 자른다.
         */
        public static void setText(Cell cell, String text) {
            if (text.length() <= MAX_CELL_CHARS) {
                cell.setCellValue(text);
                return;
            }
            int keep = MAX_CELL_CHARS - TRUNCATED_MARK.length();
            if (Character.isHighSurrogate(text.charAt(keep - 1))) keep--;   // 서로게이트 쌍을 반으로 가르지 않는다
            cell.setCellValue(text.substring(0, keep) + TRUNCATED_MARK);
        }

        @Override
        public byte[] finish() {
            ByteArrayOutputStream out = new ByteArrayOutputStream(1 << 16);
            try {
                finish(out);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return out.toByteArray();
        }

        /**
         * {@code write()} 다음은 {@code dispose()} 뿐이다 — {@code close()} 를 부르면 POI 가 패키지를
         * <b>한 번 더 저장</b>한다(zip 을 통째로 다시 만든다). 낭비인 데다 그 재저장 경로가 zip
         * 라이브러리 version 차이에 그대로 노출된다 ({@code close()} 안에서 {@code NoSuchMethodError} 가 날 수 있다).
         * 임시 파일은 dispose() 가 지운다.
         */
        @Override
        public void finish(OutputStream out) throws IOException {
            try {
                workbook.write(out);
            } finally {
                workbook.dispose();
            }
        }

        @Override
        public String contentType() {
            return "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
        }

        @Override
        public String extension() {
            return "xlsx";
        }

        /** 버릴 때도 {@code close()} 는 부르지 않는다 — 이유는 {@link #finish(OutputStream)} 주석과 같다. */
        @Override
        public void discard() {
            workbook.dispose();
        }

        /** Excel 시트명 제약: 31자 이하, {@code []:*?/\} 불가, 앞뒤 {@code '} 불가, 빈 문자열 불가. {@code suffix} 는 자르지 않는다. */
        private static String safeSheetName(String name, String suffix) {
            return cleanSheetName(name, "data", 31 - suffix.length()) + suffix;
        }

        /** 시트명 제약을 {@code room} 자 안에서 지킨 이름. 통합문서 안 유일성은 호출자 몫이다. */
        public static String cleanSheetName(String name, String fallback, int room) {
            String cleaned = (name == null ? "" : name).replaceAll("[\\[\\]:*?/\\\\]", "_").trim();
            if (cleaned.isEmpty()) cleaned = fallback;
            if (cleaned.length() > room) cleaned = cleaned.substring(0, room);
            // POI 는 앞이나 끝이 ' 인 이름을 거절한다 — 자른 뒤에 봐야 경계의 ' 도 잡힌다
            if (cleaned.startsWith("'")) cleaned = "_" + cleaned.substring(1);
            if (cleaned.endsWith("'")) cleaned = cleaned.substring(0, cleaned.length() - 1) + "_";
            return cleaned;
        }
    }

    private static String headerName(ColumnHeader column, Map<String, String> headerNames) {
        String name = headerNames.get(column.name());
        return name == null || name.isBlank() ? column.name() : name;
    }

    /**
     * 두 포맷이 공유하는 문자열 변환. 숫자를 지수 표기로 흘리지 않는 것과, 바이너리를
     * 파일에 그대로 붓지 않는 것이 목적이다.
     */
    private static String text(Object value) {
        if (value == null) return "";
        if (value instanceof BigDecimal decimal) return decimal.toPlainString();
        if (value instanceof Double || value instanceof Float) {
            // Double.toString 은 10^7 이상·10^-3 미만을 1.23456785E7 로 낸다. NaN·Infinity 에는 E 가 없다.
            String s = value.toString();
            return s.indexOf('E') < 0 ? s : new BigDecimal(s).stripTrailingZeros().toPlainString();
        }
        if (value instanceof byte[] bytes) return "<binary " + bytes.length + " bytes>";
        return String.valueOf(value);
    }
}
