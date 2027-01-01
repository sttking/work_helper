package com.daquv.quviagent.llm.common;

import java.util.Map;

import com.daquv.quviagent.llm.config.LlmConfig;

/**
 * 운영자가 provider 항목에 적은 body 조정을 Chat Completions 요청 body 의 최상위 필드에 얹는다.
 * 값이 null 이면 그 필드를 빼고, 그 밖의 값은 넣거나 통째로 바꾼다(중첩 객체를 합치지 않는다).
 *
 * <p>quvi-data 가 싣는 필드를 거부하는 gateway 를 위한 것이다 — 설정으로 끌 수 없는 필드도 여기서는 뺄 수 있다.
 */
public final class BodyOverrides {

    private BodyOverrides() {}

    public static Map<String, Object> apply(Map<String, Object> body, LlmConfig config) {
        config.getBodyOverrides().forEach((field, value) -> {
            if (value == null) {
                body.remove(field);
            } else {
                body.put(field, value);
            }
        });
        return body;
    }
}
