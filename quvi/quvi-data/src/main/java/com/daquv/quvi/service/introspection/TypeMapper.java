package com.daquv.quvi.service.introspection;

import java.util.Locale;
import java.util.Map;

/**
 * DB 네이티브 타입 → SemanticTable 컬럼의 정규화 타입(mappedType) 매핑 유틸.
 * (원본 type_mapping.py 는 더 이상 없다 — 이 클래스가 유일 출처.)
 */
public final class TypeMapper {

    private TypeMapper() {
    }

    private static final Map<String, String> TYPE_MAP = Map.ofEntries(
            Map.entry("integer", "integer"),
            Map.entry("int", "integer"),
            Map.entry("int4", "integer"),
            Map.entry("int8", "integer"),
            Map.entry("int32", "integer"),
            Map.entry("int64", "integer"),
            Map.entry("smallint", "integer"),
            // CUBRID 의 SMALLINT 별칭. 폴백 패턴에 걸리는 글자가 하나도 없어 varchar 로 떨어진다.
            Map.entry("short", "integer"),
            Map.entry("bigint", "integer"),
            Map.entry("tinyint", "integer"),
            Map.entry("mediumint", "integer"),
            Map.entry("hugeint", "integer"),
            Map.entry("float", "number"),
            Map.entry("float4", "number"),
            Map.entry("float8", "number"),
            Map.entry("float32", "number"),
            Map.entry("float64", "number"),
            Map.entry("double", "number"),
            Map.entry("double precision", "number"),
            Map.entry("real", "number"),
            Map.entry("binary_float", "number"),
            Map.entry("binary_double", "number"),
            Map.entry("bignumeric", "number"),
            Map.entry("money", "number"),
            Map.entry("smallmoney", "number"),
            // CUBRID 의 통화형. money 와 달리 이름에 걸릴 글자가 없다.
            Map.entry("monetary", "number"),
            Map.entry("varchar", "varchar"),
            Map.entry("bpchar", "varchar"),
            Map.entry("char", "varchar"),
            Map.entry("text", "varchar"),
            Map.entry("character varying", "varchar"),
            Map.entry("character", "varchar"),
            Map.entry("nvarchar", "varchar"),
            Map.entry("nchar", "varchar"),
            Map.entry("ntext", "varchar"),
            Map.entry("clob", "varchar"),
            Map.entry("nclob", "varchar"),
            Map.entry("long", "varchar"),
            Map.entry("varchar2", "varchar"),
            Map.entry("nvarchar2", "varchar"),
            Map.entry("string", "varchar"),
            Map.entry("date", "date"),
            // 날짜 없는 시각. datetime 으로 접으면 소비처가 없는 날짜를 그려 넣는다.
            Map.entry("time", "time"),
            Map.entry("timetz", "time"),
            Map.entry("time without time zone", "time"),
            Map.entry("time with time zone", "time"),
            Map.entry("timestamp", "datetime"),
            Map.entry("timestamptz", "datetime"),
            Map.entry("timestamp without time zone", "datetime"),
            Map.entry("timestamp with time zone", "datetime"),
            Map.entry("datetime", "datetime"),
            Map.entry("datetime2", "datetime"),
            // CUBRID 의 시간대 포함 datetime. 폴백은 `timestamp` 만 보므로 이름을 적어야 한다
            // (CUBRID 의 `timestamptz`·`timestampltz` 는 그 폴백에 걸려 여기 없어도 된다).
            Map.entry("datetimetz", "datetime"),
            Map.entry("datetimeltz", "datetime"),
            Map.entry("smalldatetime", "datetime"),
            Map.entry("boolean", "boolean"),
            Map.entry("bool", "boolean")
    );

    /**
     * 3단계: 파라미터 파싱(numeric/decimal/number) → 정확 매칭 → 폴백 패턴 → 기본값 varchar.
     */
    public static String mapDbTypeToDataType(String dbType) {
        if (dbType == null || dbType.isBlank()) {
            return "varchar";
        }
        String normalized = dbType.strip().toLowerCase(Locale.ROOT);

        if (normalized.startsWith("numeric") || normalized.startsWith("decimal") || normalized.startsWith("number")) {
            if (normalized.contains("(")) {
                return normalized.contains(",") ? "number" : "integer";
            }
            return "number";
        }

        String mapped = TYPE_MAP.get(normalized);
        if (mapped != null) {
            return mapped;
        }

        // interval 은 기간이지 정수가 아니다 — "int" 를 품고 있어 정수 폴백에 걸린다.
        if (normalized.contains("int") && !normalized.contains("point") && !normalized.startsWith("interval")) {
            return "integer";
        }
        if (normalized.contains("float") || normalized.contains("double") || normalized.contains("real")) {
            return "number";
        }
        if (normalized.contains("numeric") || normalized.contains("decimal") || normalized.contains("number")) {
            return "number";
        }
        if (normalized.contains("char") || normalized.contains("text") || normalized.contains("varchar")) {
            return "varchar";
        }
        if (normalized.contains("timestamp")) {
            return "datetime";
        }
        if (normalized.contains("bool")) {
            return "boolean";
        }

        return "varchar";
    }

    /** 수치 계열(integer·number)인가 — 네이티브 타입과 이미 정규화한 mappedType 을 다 받는다(정규화 결과는 다시 넣어도 그대로다). */
    public static boolean isNumeric(String type) {
        String mapped = mapDbTypeToDataType(type);
        return "integer".equals(mapped) || "number".equals(mapped);
    }
}
