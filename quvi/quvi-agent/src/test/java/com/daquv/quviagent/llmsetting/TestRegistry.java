package com.daquv.quviagent.llmsetting;

/** 시험이 DB 를 직접 비운 뒤 등록의 쥔 답을 버리는 자리 — 다른 패키지의 시험이 쓴다. */
public final class TestRegistry {

    private TestRegistry() {
    }

    public static void forget(LlmRegistry registry) {
        registry.forget();
    }
}
