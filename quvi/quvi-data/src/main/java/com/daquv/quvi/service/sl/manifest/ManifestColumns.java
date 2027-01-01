package com.daquv.quvi.service.sl.manifest;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * manifest semantic table 의 열 목록 — 질의 표면에 오른 열({@value #ACTIVE})과 내려간 열({@value #INACTIVE}).
 *
 * <p>내려간 열은 semantic schema 가 아니다. 이름 해소·판정·셰이핑은 {@link #active} 만 읽고, 내려간 열은 두 자리만 읽는다:
 * 그 열에 남은 Masking·암호화 값을 계속 거는 자리와, 그 물리 이름이 다른 열의 semantic 이름에 가로채이지 않게 하는 자리.
 */
public final class ManifestColumns {

    public static final String ACTIVE = "columns";
    public static final String INACTIVE = "inactive_columns";

    private ManifestColumns() {
    }

    public static List<Map<String, Object>> active(Map<?, ?> table) {
        return listOf(table, ACTIVE);
    }

    public static List<Map<String, Object>> inactive(Map<?, ?> table) {
        return listOf(table, INACTIVE);
    }

    /** 활성 열 다음에 내려간 열. */
    public static List<Map<String, Object>> withInactive(Map<?, ?> table) {
        List<Map<String, Object>> out = new ArrayList<>(active(table));
        out.addAll(inactive(table));
        return out;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> listOf(Map<?, ?> table, String key) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (table == null || !(table.get(key) instanceof List<?> list)) {
            return out;
        }
        for (Object entry : list) {
            if (entry instanceof Map<?, ?> column) {
                out.add((Map<String, Object>) column);
            }
        }
        return out;
    }
}
