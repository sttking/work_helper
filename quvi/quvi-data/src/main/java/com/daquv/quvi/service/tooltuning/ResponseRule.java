package com.daquv.quvi.service.tooltuning;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.Locale;

/**
 * tool 응답 문구를 고치는 규칙 하나. {@code code} 는 {@code error.code} 이거나 성공 응답을 가리키는 {@link #SUCCESS}.
 *
 * <p>{@code contains} 가 비어 있지 않으면 원래 {@code error.message} 에 그 문자열이 들어 있을 때만 맞는다 — 같은 code 가
 * 여러 문구를 쓰기 때문이다. 핸들러에는 문구의 안정된 키가 없어 이 부분 문자열이 규칙과 코드를 잇는 유일한 끈이다.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ResponseRule(String id, String tool, String code, String contains, Mode mode, String text) {

    public static final String SUCCESS = "SUCCESS";

    public enum Mode {
        /** 오류 응답의 {@code error.message} 를 {@code text} 로 바꾼다. */
        REPLACE,
        /** 원래 문구 뒤에(성공 응답은 응답 뒤에) {@code text} 를 잇는다. */
        APPEND;

        public static Mode parse(String raw) {
            return raw == null ? null : Mode.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        }
    }

    public boolean forSuccess() {
        return SUCCESS.equals(code);
    }
}
