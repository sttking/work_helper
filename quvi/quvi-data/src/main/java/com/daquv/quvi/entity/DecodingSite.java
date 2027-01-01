package com.daquv.quvi.entity;

/** Decoding Rule 이 걸리는 자리. DB 에 이름 그대로 저장된다 — 이름을 바꾸지 말 것. */
public enum DecodingSite {
    /** SQL 실행 tool 의 인자 속, column 과 견준 리터럴. */
    VALUE,
    /** 추론도 tool 호출도 아닌, 사용자가 읽는 답변 본문. */
    ANSWER_TEXT,
    /** MakeDataResponse 의 template 인자 속 구멍. */
    TEMPLATE
}
