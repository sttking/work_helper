package com.daquv.quvi.service.sql;

import java.util.Locale;

/**
 * DB Proxy 가 {@code success:false} 로 보고한 질의 실패에 붙일 사용자 안내 문장을 고르는 분류자.
 *
 * <p>판정은 <b>벤더 원문 문구에 대한 휴리스틱</b>이다 — wire 캐리어에는 분류 코드 필드가 없고
 * 늘리지 않는다(이미 배포된 DB Proxy 구현이 전부 규격 위반이 된다). 그래서 못 맞히면
 * {@link #UNKNOWN} 으로 접는다. 호출부가 원문을 항상 뒤에 실으므로 오분류의 피해는 앞 문장 한 줄이다.
 *
 * <p>함정: 분류 실패로 예외를 던지지 말 것 — 안내 문장을 고르는 일이 질의 실패 보고 자체를 삼킨다.
 */
enum ProxyErrorCode {

    /** 권한 마스킹이 "없는 객체"로 보고되는 DBMS 가 있어 {@link #OBJECT_NOT_FOUND} 보다 먼저 본다. */
    PERMISSION_DENIED("대상 DB에서 해당 데이터를 조회할 권한이 없습니다.",
            "permission denied", "access denied", "insufficient privilege", "not authorized",
            "권한이 없"),

    OBJECT_NOT_FOUND("질의에 사용된 테이블·컬럼을 대상 DB에서 찾을 수 없습니다.",
            "does not exist", "doesn't exist", "not found", "no such table", "no such column",
            "unknown table", "unknown column", "unknown database", "invalid identifier",
            "찾을 수 없"),

    SYNTAX_ERROR("생성된 질의문에 문법 오류가 있습니다.",
            "syntax error", "parse error", "parser error", "unexpected token", "invalid sql"),

    TIMEOUT("질의가 제한 시간 내에 끝나지 않았습니다.",
            "timeout", "timed out", "statement timeout", "query cancel",
            "canceling statement due to user request", "maximum statement execution time exceeded",
            "max_statement_time exceeded"),

    UNKNOWN("DB Proxy가 질의를 처리하지 못했습니다.");

    private final String userMessage;
    private final String[] needles;

    ProxyErrorCode(String userMessage, String... needles) {
        this.userMessage = userMessage;
        this.needles = needles;
    }

    String userMessage() {
        return userMessage;
    }

    /** 선언 순서가 우선순위다 — 앞선 상수가 먼저 걸린다. */
    static ProxyErrorCode classify(String rawError) {
        if (rawError == null || rawError.isBlank()) {
            return UNKNOWN;
        }
        String lower = rawError.toLowerCase(Locale.ROOT);
        for (ProxyErrorCode code : values()) {
            for (String needle : code.needles) {
                if (lower.contains(needle)) {
                    return code;
                }
            }
        }
        return UNKNOWN;
    }
}
