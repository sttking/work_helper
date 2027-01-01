package com.daquv.quvi.service.checkpoint;

import java.util.LinkedHashMap;
import java.util.Map;

/** 항목의 모습 한 벌 — 칸 이름과 값을 차례대로. 값이 null 인 칸도 남는다(그 칸이 비어 있었다는 사실). */
public final class VersionState {

    private VersionState() {
    }

    public static Map<String, Object> of(Object... keyValues) {
        if (keyValues.length % 2 != 0) throw new IllegalArgumentException("칸 이름과 값이 짝을 이루지 않습니다");
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) out.put((String) keyValues[i], keyValues[i + 1]);
        return out;
    }
}
