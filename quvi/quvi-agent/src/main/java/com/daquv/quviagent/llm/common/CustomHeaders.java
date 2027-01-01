package com.daquv.quviagent.llm.common;

import java.util.Map;

import com.daquv.quviagent.llm.config.LlmConfig;

/**
 * 운영자가 provider 항목에 적은 header 를 client 가 만든 header 위에 얹는다. 같은 이름이면 운영자 값이 이긴다 —
 * gateway 가 인증 header 를 자기 방식으로 요구하는 경우가 이 기능의 주 용도다.
 */
public final class CustomHeaders {

    /** 값이 이것인 header 는 요청마다 그 요청의 cache 라우팅 키를 싣는다 — {@link #applyCacheKey}. */
    public static final String CACHE_KEY_VALUE = "{cache_key}";

    private CustomHeaders() {}

    /** 키를 싣는 header 는 여기서 싣지 않는다 — 요청을 아는 쪽이 {@link #applyCacheKey} 로 싣는다. */
    public static Map<String, String> apply(Map<String, String> headers, LlmConfig config) {
        return apply(headers, config.getAllCustomHeaders());
    }

    /** 요청을 보낼 {@link LlmConfig} 가 없는 호출(다른 공급자로 가는 웹 검색)용 — 키 header 는 같은 이유로 싣지 않는다. */
    public static Map<String, String> apply(Map<String, String> headers, Map<String, String> operatorHeaders) {
        operatorHeaders.forEach((name, value) -> {
            if (value != null && !value.isBlank() && !CACHE_KEY_VALUE.equals(value.trim())) {
                put(headers, name, value);
            }
        });
        return headers;
    }

    /**
     * 운영자가 값을 {@value #CACHE_KEY_VALUE} 로 적은 header 에 이 요청의 키를 싣는다. 키가 없는 요청(대화에 묶이지 않은
     * 호출)에는 그 header 를 싣지 않는다 — 자리표시자 글자가 그대로 나가면 모든 요청이 한 키로 묶인다.
     */
    public static Map<String, String> applyCacheKey(Map<String, String> headers, LlmConfig config, String cacheKey) {
        if (cacheKey == null || cacheKey.isBlank()) {
            return headers;
        }
        config.getAllCustomHeaders().forEach((name, value) -> {
            if (value != null && CACHE_KEY_VALUE.equals(value.trim())) {
                put(headers, name, cacheKey);
            }
        });
        return headers;
    }

    /**
     * header 이름은 대소문자를 가리지 않는다 — 그냥 {@code put} 하면 {@code authorization} 과
     * {@code Authorization} 이 둘 다 나가 서버마다 다른 쪽을 읽는다.
     */
    public static void put(Map<String, String> headers, String name, String value) {
        headers.keySet().removeIf(existing -> existing.equalsIgnoreCase(name));
        headers.put(name, value);
    }
}
