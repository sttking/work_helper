package com.daquv.quviagent.fixture;

import java.util.List;
import java.util.Map;

/**
 * {@code Map<String, Object>} 로 표현된 JSON 바디에서 하위 구조를 꺼낸다.
 *
 * <p>키가 없으면 {@code get} 은 null 을 돌려주고, 그 null 은 다음 줄에서 NPE 가 된다 —
 * 스택만 남고 "어느 키가 없었는지"는 안 남는다. 여기서 키 이름과 실제 키 목록을 함께 실어
 * {@link AssertionError} 로 끊는다.
 */
public final class JsonMaps {

    private JsonMaps() {
    }

    @SuppressWarnings("unchecked")
    public static List<Map<String, Object>> listAt(Map<String, Object> body, String key) {
        return (List<Map<String, Object>>) require(body, key);
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> mapAt(Map<String, Object> body, String key) {
        return (Map<String, Object>) require(body, key);
    }

    private static Object require(Map<String, Object> body, String key) {
        Object value = body == null ? null : body.get(key);
        if (value == null) {
            throw new AssertionError("키 '" + key + "' 가 없다 — 실제 키: "
                    + (body == null ? "(바디가 null)" : body.keySet().toString()));
        }
        return value;
    }
}
