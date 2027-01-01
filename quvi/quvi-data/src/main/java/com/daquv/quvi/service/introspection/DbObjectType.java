package com.daquv.quvi.service.introspection;

import java.util.Locale;

/**
 * Semantic Layer import용 정규화된 DB 객체 종류.
 * UI 그룹·탭 표시와 코멘트 조회 분기(FUNCTION 스킵)의 기준값.
 */
public final class DbObjectType {

    public static final String TABLE = "TABLE";
    public static final String VIEW = "VIEW";
    public static final String FUNCTION = "FUNCTION";
    /**
     * SQL2API 게이트웨이가 SQL로 노출하는 외부 API endpoint.
     * 의미적으로는 테이블/뷰와 동일하게 SemanticTable에 정착되며, 본 상수는 source 구분(UI 탭/배지)에만 사용된다.
     */
    public static final String API = "API";

    private DbObjectType() {
    }

    /**
     * 방언별 raw tableType 값을 TABLE/VIEW/FUNCTION/API 중 하나로 정규화.
     * 매칭 실패 시 raw 값을 대문자로 되돌려준다 (UI는 처음 보는 종류라도 그대로 노출).
     */
    public static String normalize(String rawType) {
        if (rawType == null || rawType.isBlank()) {
            return TABLE;
        }
        String upper = rawType.trim().toUpperCase(Locale.ROOT);
        return switch (upper) {
            case "BASE TABLE", "TABLE", "FOREIGN TABLE", "PARTITIONED TABLE", "EXTERNAL" -> TABLE;
            case "VIEW", "MATERIALIZED VIEW", "MATERIALIZED_VIEW", "SNAPSHOT" -> VIEW;
            case "FUNCTION" -> FUNCTION;
            case "API" -> API;
            default -> upper;
        };
    }
}
