package com.daquv.quviagent.trigger;

/** 트리거를 고치는 요청을 받지 않았다 — {@code code} 는 점으로 이은 열린 글이고 글은 모델·로그가 읽는다. 아무것도 쓰지 않았다. */
final class TriggerRefused extends RuntimeException {

    static final String NOT_FOUND = "trigger.notFound";
    static final String INVALID = "trigger.invalid";
    static final String LIMIT = "trigger.limit";

    private final String code;

    TriggerRefused(String code, String message) {
        super(message);
        this.code = code;
    }

    String code() {
        return code;
    }

    static TriggerRefused invalid(String message) {
        return new TriggerRefused(INVALID, message);
    }

    static TriggerRefused notFound() {
        return new TriggerRefused(NOT_FOUND, "no trigger of yours has that triggerId");
    }
}
