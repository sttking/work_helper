package com.daquv.quvi.service.eval.casefile;

import com.daquv.quvi.exception.BusinessException;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Purpose: invariant — 반출한 표는 같은 표로 다시 읽힌다(xlsx 는 문자열 셀, CSV 는 UTF-8 BOM + RFC 4180 따옴표 — gold SQL 은
 * 거의 항상 여러 줄이라 따옴표 안 개행이 핵심이다). 읽은 행의 번호는 파일에서 사람이 보는 번호이고 빈 행도 번호를 먹는다.
 * 엑셀의 숫자 셀은 CSV·JSON 에서 같은 값을 쓴 것과 같은 문자열로 읽힌다(소수를 끊지 않는다).
 * 반출 CSV 에서 수식 문자(=·+·-·@·탭·CR)로 시작하는 셀은 엑셀이 실행하지 않게 {@code '} 로 시작하고, 다시 읽으면 원래 값이다.
 * 열 수 없는 워크북은 원인(암호·문서보안)이 담긴 문구로 거부된다 — incident 2026-09-15: 은행에서 DRM 걸린 xlsx 업로드가
 * "알 수 없는 에러" 로만 보였다.
 */
class EvalCaseSheetsTest {

    private static final List<List<String>> ROWS = List.of(
            List.of("질문1", "SELECT 1"),
            List.of("따옴표\"·쉼표,·줄바꿈\n포함", "SELECT a,\n       b\nFROM t"));

    @Test
    void xlsx_writtenThenRead_roundTripsHeaderAndRows() throws Exception {
        byte[] bytes = EvalCaseSheets.writeXlsx("eval-cases", List.of("question", "goldSql"), ROWS);

        EvalCaseSheets.Table table = EvalCaseSheets.read("x.xlsx", bytes);

        assertThat(table.header()).containsExactly("question", "goldSql");
        assertThat(table.rows()).extracting(EvalCaseSheets.SheetRow::number, EvalCaseSheets.SheetRow::cells)
                .containsExactly(tuple(2, ROWS.get(0)), tuple(3, ROWS.get(1)));
    }

    @Test
    void csv_writtenThenRead_roundTripsQuotingAndStartsWithUtf8Bom() throws Exception {
        byte[] bytes = EvalCaseSheets.writeCsv(List.of("question", "goldSql"), ROWS);

        assertThat(new byte[]{bytes[0], bytes[1], bytes[2]}).isEqualTo(new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF});
        EvalCaseSheets.Table table = EvalCaseSheets.read("x.csv", bytes);

        // BOM 이 첫 셀에 섞이면 열 이름 매칭이 깨진다
        assertThat(table.header()).containsExactly("question", "goldSql");
        assertThat(table.rows()).extracting(EvalCaseSheets.SheetRow::cells).containsExactlyElementsOf(ROWS);
    }

    @Test
    void csv_formulaLeadingCells_areWrittenAsTextAndReadBackUnchanged() throws Exception {
        List<List<String>> rows = List.of(
                List.of("=HYPERLINK(\"http://x\",\"y\")", "-- 주석\nSELECT 1"),
                List.of("+1", "@SUM(A1)"),
                List.of("'=이미 따옴표", "'평범한 따옴표"));

        byte[] bytes = EvalCaseSheets.writeCsv(List.of("question", "goldSql"), rows);

        List<List<String>> written = EvalCaseSheets.parseCsv(
                new String(bytes, StandardCharsets.UTF_8).substring(1));
        assertThat(written.subList(1, written.size())).allSatisfy(r -> assertThat(r)
                .allSatisfy(cell -> assertThat(cell).doesNotStartWith("=").doesNotStartWith("+")
                        .doesNotStartWith("-").doesNotStartWith("@")));
        assertThat(written.get(3)).containsExactly("''=이미 따옴표", "'평범한 따옴표");
        assertThat(EvalCaseSheets.read("x.csv", bytes).rows())
                .extracting(EvalCaseSheets.SheetRow::cells).containsExactlyElementsOf(rows);
    }

    @Test
    void rowNumbers_followTheFile_blankRowsStillCount() throws Exception {
        // 시트: 0행 헤더, 1행 빈 행(건너뜀), 2행 데이터 — 사람이 보는 번호는 3
        byte[] bytes;
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("s");
            sheet.createRow(0).createCell(0).setCellValue("question");
            Row data = sheet.createRow(2);
            data.createCell(0).setCellValue("질문");
            data.createCell(1).setCellValue("SELECT 1");
            wb.write(out);
            bytes = out.toByteArray();
        }

        assertThat(EvalCaseSheets.read("x.xlsx", bytes).rows())
                .extracting(EvalCaseSheets.SheetRow::number).containsExactly(3);
    }

    @Test
    void numericCells_readAsTheSameTextCsvWouldCarry() throws Exception {
        // 사람이 엑셀에서 숫자로 친 tolerance — 정수로 끊으면 0.05 가 0 이 되어 더 엄한 채점으로 저장됐다.
        byte[] bytes;
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("s");
            Row header = sheet.createRow(0);
            header.createCell(0).setCellValue("question");
            header.createCell(1).setCellValue("tolerance");
            header.createCell(2).setCellValue("count");
            Row data = sheet.createRow(1);
            data.createCell(0).setCellValue("질문");
            data.createCell(1).setCellValue(0.05);
            data.createCell(2).setCellValue(3.0);
            wb.write(out);
            bytes = out.toByteArray();
        }
        byte[] csv = "question,tolerance,count\n질문,0.05,3\n".getBytes(StandardCharsets.UTF_8);

        List<String> fromXlsx = EvalCaseSheets.read("x.xlsx", bytes).rows().get(0).cells();

        assertThat(fromXlsx).containsExactly("질문", "0.05", "3");
        assertThat(fromXlsx).isEqualTo(EvalCaseSheets.read("x.csv", csv).rows().get(0).cells());
    }

    @Test
    void formulaCells_readAsTheValueExcelShows_notTheFormulaSource() throws Exception {
        // incident: 수식 셀을 원문(A2&" 매출")으로 읽어, 아무도 치지 않은 질문이 경고 없이 Eval Case 로 저장됐다.
        byte[] bytes;
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("s");
            Row header = sheet.createRow(0);
            header.createCell(0).setCellValue("question");
            header.createCell(1).setCellValue("tolerance");
            header.createCell(2).setCellValue("flag");
            Row data = sheet.createRow(1);
            data.createCell(3).setCellValue("월");
            data.createCell(0).setCellFormula("D2&\" 매출\"");
            data.createCell(1).setCellFormula("0.5/10");
            data.createCell(2).setCellFormula("1=1");
            wb.getCreationHelper().createFormulaEvaluator().evaluateAll();
            wb.write(out);
            bytes = out.toByteArray();
        }

        List<String> cells = EvalCaseSheets.read("x.xlsx", bytes).rows().get(0).cells();

        assertThat(cells).containsExactly("월 매출", "0.05", "true", "월");
    }

    @Test
    void csv_blankLinesAreSkipped_butLeaveNumberGaps() throws Exception {
        byte[] bytes = "question,goldSql\n,\n질문,SELECT 1\n".getBytes(StandardCharsets.UTF_8);

        assertThat(EvalCaseSheets.read("x.csv", bytes).rows())
                .extracting(EvalCaseSheets.SheetRow::number, EvalCaseSheets.SheetRow::cells)
                .containsExactly(tuple(3, List.of("질문", "SELECT 1")));
    }

    @Test
    void csv_acceptsCrlfAndBareCr_withoutLosingCharacters() {
        List<List<String>> parsed = EvalCaseSheets.parseCsv("a,b\r\nc,d\re,f");

        assertThat(parsed).containsExactly(List.of("a", "b"), List.of("c", "d"), List.of("e", "f"));
    }

    @Test
    void csv_quoteInsideUnquotedCell_staysLiteral() {
        // 스크립트가 만든 파일의 식별자 따옴표가 사라져 Gold SQL 의 뜻이 바뀌던 문제 — 셀 맨 앞의 따옴표만 인용을 연다.
        List<List<String>> parsed = EvalCaseSheets.parseCsv(
                "질문,SELECT \"ORDER_ID\" FROM \"ORDERS\"\r\n\"a,b\",\"say \"\"hi\"\"\"\r\n");

        assertThat(parsed).containsExactly(
                List.of("질문", "SELECT \"ORDER_ID\" FROM \"ORDERS\""),
                List.of("a,b", "say \"hi\""));
    }

    @Test
    void unreadableWorkbook_isRefusedWithTheCause() {
        // DRM 래퍼는 POI 입장에서 "xlsx 도 xls 도 아닌 바이트" 다.
        byte[] drm = "NOT-A-WORKBOOK".getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> EvalCaseSheets.read("drm.xlsx", drm))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("문서보안");
    }

    @Test
    void legacyXls_isReadable() throws Exception {
        // XSSFWorkbook 직결 시절엔 .xls 가 무조건 깨졌다 — WorkbookFactory 전환 잠금.
        byte[] bytes;
        try (Workbook wb = new HSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("Sheet1");
            sheet.createRow(0).createCell(0).setCellValue("question");
            sheet.getRow(0).createCell(1).setCellValue("goldSql");
            sheet.createRow(1).createCell(0).setCellValue("질문1");
            sheet.getRow(1).createCell(1).setCellValue("SELECT 1");
            wb.write(out);
            bytes = out.toByteArray();
        }

        EvalCaseSheets.Table table = EvalCaseSheets.read("x.xls", bytes);

        assertThat(table.header()).containsExactly("question", "goldSql");
        assertThat(table.rows()).extracting(EvalCaseSheets.SheetRow::cells)
                .containsExactly(List.of("질문1", "SELECT 1"));
    }

    @Test
    void missingFilenameAndUnsupportedExtension_areRefused() {
        assertThatThrownBy(() -> EvalCaseSheets.read(null, new byte[0]))
                .isInstanceOf(BusinessException.class).hasMessageContaining("파일명");
        assertThatThrownBy(() -> EvalCaseSheets.read("cases.txt", new byte[0]))
                .isInstanceOf(BusinessException.class).hasMessageContaining("지원하지 않는 파일 형식");
    }
}
