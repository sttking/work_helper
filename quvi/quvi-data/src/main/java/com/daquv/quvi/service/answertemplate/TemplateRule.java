package com.daquv.quvi.service.answertemplate;

/** 템플릿 구멍이 어긴 규칙의 갈래 — 호출자가 읽는 {@code rule} 값이며 이름이 곧 wire 값이다. */
public enum TemplateRule {
    /** 행을 거르거나 묶거나 정렬하는 식 — 문법에 표를 내는 연산이 없다. */
    FRAME_OPERATION,
    /** {@code [a:b]} 슬라이스·lambda·dict 처럼 구멍 안의 {@code :} 를 쓰는 식. */
    SLICE_OR_LAMBDA,
    UNKNOWN_COLUMN,
    UNKNOWN_NAME,
    TABLE_NOT_SPECIFIED,
    NOT_A_NUMBER,
    FORMAT_SPEC,
    POSITION_OUT_OF_RANGE,
    EMPTY_AGGREGATE,
    NOT_A_VALUE,
    DIVISION_BY_ZERO,
    /** {@code a - b / a * 100} 처럼 차이를 묶지 않고 나눈 식 — 계산은 되지만 쓴 뜻의 값이 아니다. */
    MISSING_PARENTHESES,
    /** 괄호·따옴표·허용되지 않는 함수나 메서드 같은 문법 오류. */
    SYNTAX,
    OTHER
}
