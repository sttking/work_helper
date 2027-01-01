package com.daquv.quviagent.workspace;

import java.math.BigDecimal;

import org.apache.poi.ss.SpreadsheetVersion;
import org.apache.poi.ss.usermodel.Cell;

/** 셀·시트 이름 쓰기 규칙 — xlsx 를 쓰는 곳(표 쓰기·양식 채우기)이 같이 쓴다. */
final class XlsxCells {

    private static final int MAX_EXCEL_DIGITS = 15;
    private static final int MAX_CELL_CHARS = SpreadsheetVersion.EXCEL2007.getMaxTextLength();
    private static final String TRUNCATED_MARK = "… (잘림)";

    private XlsxCells() {}

    /**
     * 숫자 셀은 double 이고 Excel 은 15자리까지만 다룬다 — 정수부가 15자리를 넘는 값(BIGINT 키·계좌번호)은 숫자 셀로
     * 넣으면 자릿수가 조용히 바뀌므로 글자 셀로 둔다. 정수부가 들어가면 숫자 셀이다: 소수부 끝자리가 반올림되는 대신
     * AVG·비율 같은 긴 소수 열이 Excel 에서 합계·정렬된다.
     */
    static void setNumber(Cell cell, BigDecimal exact) {
        BigDecimal v = exact.stripTrailingZeros();
        if (v.precision() <= MAX_EXCEL_DIGITS || v.precision() - v.scale() <= MAX_EXCEL_DIGITS) {
            cell.setCellValue(exact.doubleValue());
        } else {
            setText(cell, exact.toPlainString());
        }
    }

    /**
     * 글자 셀 — Excel 셀은 32,767자까지다. POI 는 넘으면 예외를 던지는데 어느 셀 때문인지 알 수 없으니, 넘는 글자는
     * 표지를 달아 자른다.
     */
    static void setText(Cell cell, String text) {
        if (text.length() <= MAX_CELL_CHARS) {
            cell.setCellValue(text);
            return;
        }
        int keep = MAX_CELL_CHARS - TRUNCATED_MARK.length();
        if (Character.isHighSurrogate(text.charAt(keep - 1))) keep--;   // 서로게이트 쌍을 반으로 가르지 않는다
        cell.setCellValue(text.substring(0, keep) + TRUNCATED_MARK);
    }

    /** 시트명 제약을 {@code room} 자 안에서 지킨 이름. 통합문서 안 유일성은 호출자 몫이다. */
    static String cleanSheetName(String name, String fallback, int room) {
        String cleaned = (name == null ? "" : name).replaceAll("[\\[\\]:*?/\\\\]", "_").trim();
        if (cleaned.isEmpty()) cleaned = fallback;
        if (cleaned.length() > room) cleaned = cleaned.substring(0, room);
        // POI 는 앞이나 끝이 ' 인 이름을 거절한다 — 자른 뒤에 봐야 경계의 ' 도 잡힌다
        if (cleaned.startsWith("'")) cleaned = "_" + cleaned.substring(1);
        if (cleaned.endsWith("'")) cleaned = cleaned.substring(0, cleaned.length() - 1) + "_";
        return cleaned;
    }
}
