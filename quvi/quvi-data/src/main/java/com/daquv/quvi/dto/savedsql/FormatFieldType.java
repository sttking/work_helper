package com.daquv.quvi.dto.savedsql;

public enum FormatFieldType {
    // 서버 시계 기반 enum (today, yesterday, ...). 클라이언트 override 불가.
    SERVER_RELATIVE,
    // 단일 ISO 8601 날짜 (yyyy-MM-dd).
    DATE,
    // 두 ISO 8601 날짜 pair (start ≤ end). SQL 템플릿에서 `{{<name>_start}}` / `{{<name>_end}}` 두 placeholder로 치환.
    DATE_RANGE,
    // 저장 시점에 정한 허용 값 중 하나. SQL 템플릿에서 따옴표 안('{{<name>}}')에만 선다 — 값은 문자열 리터럴 안으로만 들어간다.
    STRING_ENUM,
    // 선언한 min·max 안의 정수. SQL 템플릿에서 따옴표 밖({{<name>}})에만 선다 — 음수는 괄호로 감싸 끼운다('-' 둘이 주석을 열지 않게).
    INTEGER,
    // 선언한 maxLength 이하의 문자열. 따옴표·백슬래시·제어문자는 받지 않고, STRING_ENUM 처럼 따옴표 안('{{<name>}}')에만 선다.
    STRING
}
