package com.daquv.quvi.service.sql;

import java.util.List;

/**
 * 문장이 semantic schema 밖을 짚어 실행하지 않은 까닭.
 *
 * <p>{@code names} 는 문장에 쓰인 이름 그대로다. 숨긴 열과 오타를 가르지 않는다 — 가르면 그 이름이 DB 에 있다는 사실이 알려진다.
 *
 * @param code {@link #UNKNOWN_TABLE} 또는 {@link #UNKNOWN_COLUMN}. 응답 등급으로 나간다
 */
public record SemanticSchemaRefusal(String code, List<String> names, String message) {

    public static final String UNKNOWN_TABLE = "unknown_table";
    public static final String UNKNOWN_COLUMN = "unknown_column";

    public SemanticSchemaRefusal {
        names = names == null ? List.of() : List.copyOf(names);
    }
}
