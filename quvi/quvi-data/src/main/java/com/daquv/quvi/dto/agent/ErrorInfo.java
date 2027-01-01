package com.daquv.quvi.dto.agent;

/**
 * 구조적 에러 정보 — flat 한 {@code errorAnswer} string 을 대체. {@code status=FAILED} 일 때 동반.
 * 필드는 additive: type/code 는 프로그램적 분기용(미정이면 null), message 는 사람용.
 */
public record ErrorInfo(String type, String code, String message) {

    public static ErrorInfo of(String type, String message) {
        return new ErrorInfo(type, null, message);
    }
}
