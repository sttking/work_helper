package com.daquv.quvi.sqlast;

/**
 * 파싱할 수 없는 SQL. <b>이 예외가 던져지지 않고 조용히 다르게 읽히는 것이 훨씬 위험하다</b> —
 * 근사 방언으로 읽던 시절 {@code SELECT CURRENT DATE FROM SYSIBM.SYSDUMMY1} 이 에러 없이
 * "컬럼 + alias" 로 파싱되던 것이 그 예다. 모르는 문법은 여기서 멈춘다.
 */
public class ParseException extends RuntimeException {

    public ParseException(String message, int line, int col) {
        super(message + " (line " + line + ", col " + col + ")");
    }

    public ParseException(String message) {
        super(message);
    }
}
