package com.daquv.quviagent.market;

/** 받지 않은 마켓의 읽기·쓰기 — {@code code} 는 화면이 문구를 고르는 이름, {@code status} 는 HTTP 상태다. 아무것도 남지 않았다. */
public class MarketRefused extends RuntimeException {

    private final String code;
    private final int status;

    MarketRefused(String code, int status, String message) {
        super(message);
        this.code = code;
        this.status = status;
    }

    static MarketRefused invalid(String code, String message) {
        return new MarketRefused(code, 400, message);
    }

    static MarketRefused forbidden(String message) {
        return new MarketRefused("auth.forbidden", 403, message);
    }

    static MarketRefused notFound() {
        return new MarketRefused("market.notFound", 404, "no such item in the market");
    }

    static MarketRefused conflict(String code, String message) {
        return new MarketRefused(code, 409, message);
    }

    public String code() {
        return code;
    }

    public int status() {
        return status;
    }
}
