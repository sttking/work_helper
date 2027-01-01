package com.daquv.quviagent.customcontext;

/** 받지 않은 읽기·쓰기 — {@code code} 는 화면이 문구를 고르는 점 찍은 이름이고 {@code status} 는 HTTP 상태다. 아무것도 남지 않았다. */
public class CustomContextRejected extends RuntimeException {

    private final String code;
    private final int status;

    CustomContextRejected(String code, int status, String message) {
        super(message);
        this.code = code;
        this.status = status;
    }

    static CustomContextRejected invalid(String code, String message) {
        return new CustomContextRejected(code, 400, message);
    }

    static CustomContextRejected notFound() {
        return new CustomContextRejected("customContext.notFound", 404, "no such memory or skill");
    }

    static CustomContextRejected forbidden(String message) {
        return new CustomContextRejected("auth.forbidden", 403, message);
    }

    static CustomContextRejected conflict(String code, String message) {
        return new CustomContextRejected(code, 409, message);
    }

    public String code() {
        return code;
    }

    public int status() {
        return status;
    }
}
