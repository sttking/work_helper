package com.daquv.quvi.entity;

import java.util.List;
import java.util.Locale;

/**
 * 결과 column type({@code ColumnMetadata.type})의 닫힌 어휘 — 물리 타입(semantic column {@code type})이 아니다.
 * 소비처가 이 값을 보고 숫자·날짜·시간 포맷을 고른다. semantic column 의 Display Type 과 LABEL node 의 응답 enum 이
 * 같은 목록을 쓴다.
 */
public final class ColumnDisplayType {

    public static final List<String> ALL =
            List.of("integer", "number", "varchar", "date", "datetime", "time", "boolean");

    private ColumnDisplayType() {
    }

    /**
     * 빈 값은 미지정(null). 어휘 밖의 값은 던진다 — 조용히 미지정으로 접으면 오타가 저작 누락으로 보인다.
     */
    public static String parse(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String v = raw.strip().toLowerCase(Locale.ROOT);
        if (!ALL.contains(v)) {
            throw new IllegalArgumentException("Display type must be one of " + ALL + ": " + raw);
        }
        return v;
    }
}
