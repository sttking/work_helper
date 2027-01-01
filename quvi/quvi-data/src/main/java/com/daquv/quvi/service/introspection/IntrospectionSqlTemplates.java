package com.daquv.quvi.service.introspection;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

/**
 * introspection SQL 템플릿 — JDBC strategy(PreparedStatement)가 쓴다.
 * 호출자는 {@link InformationSchemaIntrospectionStrategy}(postgres/mysql/tsql/duckdb) 하나뿐이다 — Oracle·BigQuery 는 각자 전용
 * strategy 가 자기 SQL·SDK 로 처리하므로 여기에는 그 SQL 을 두지 않는다(두 벌이 되면 한쪽만 고쳐도 아무것도 알려 주지 않는다).
 *
 * 반환값은 {@link SqlAndParams} (SQL + 위치 기반 ? 파라미터 리스트 — ps.setString(i+1, params.get(i))).
 *
 * 여기에는 listTables/listColumns의 기본 SQL만 둔다.
 * 함수/뷰별 보조 쿼리, comment 조회 등 JDBC-only 로직은 각 strategy에 남긴다.
 */
public final class IntrospectionSqlTemplates {

    private IntrospectionSqlTemplates() {
    }

    public record SqlAndParams(String sql, List<Object> params) {}

    /** ANSI {@code information_schema} — postgres/mysql/tsql/snowflake/duckdb 가 같은 문장을 쓴다. */
    public static SqlAndParams listTables(String schema) {
        return ansiListTables(schema, schema != null && !schema.isBlank());
    }

    public static SqlAndParams listColumns(String tableName, String schema) {
        return ansiListColumns(tableName, schema, schema != null && !schema.isBlank());
    }

    /**
     * 테이블 반환형 함수(TVF) 목록.
     * 결과 행 셰이프는 listTables와 동일하게 (table_name, table_schema, table_type='FUNCTION') 로 alias.
     * 미지원 dialect는 null 반환 — 호출 측에서 skip.
     * - postgres: pg_proc.prokind='f' AND (proretset=true OR proargmodes IS NOT NULL)
     * - tsql(MSSQL): information_schema.routines (routine_type='FUNCTION', data_type='TABLE')
     * - 그 밖(mysql/snowflake/duckdb 등): TVF 미지원 또는 카탈로그 노출 미지원 → null
     *
     * {@code systemSchemas} 는 schema 미지정일 때 제외할 schema 이름들이다 — 테이블·뷰를 거르는 strategy 의 set 을 그대로
     * 넘긴다(여기에 따로 적으면 한쪽에만 추가된 schema 의 함수나 테이블만 목록에 새어 나온다).
     */
    public static SqlAndParams listFunctions(String dialect, String schema, Collection<String> systemSchemas) {
        boolean hasSchema = schema != null && !schema.isBlank();
        return switch (dialect) {
            case "postgres" -> postgresListFunctions(schema, hasSchema, systemSchemas);
            case "tsql" -> mssqlListFunctions(schema, hasSchema, systemSchemas);
            default -> null;
        };
    }

    // -------- ANSI (postgres / mysql / mssql / snowflake) --------

    private static SqlAndParams ansiListTables(String schema, boolean hasSchema) {
        if (hasSchema) {
            return new SqlAndParams(
                    "SELECT table_name, table_schema, table_type FROM information_schema.tables "
                            + "WHERE table_schema = ?",
                    List.of(schema));
        }
        return new SqlAndParams(
                "SELECT table_name, table_schema, table_type FROM information_schema.tables "
                        + "WHERE table_type IN ('BASE TABLE', 'VIEW')",
                List.of());
    }

    private static SqlAndParams ansiListColumns(String tableName, String schema, boolean hasSchema) {
        String base = "SELECT column_name, data_type, is_nullable, ordinal_position, column_default, "
                + "character_maximum_length, numeric_precision, numeric_scale "
                + "FROM information_schema.columns WHERE table_name = ? ";
        if (hasSchema) {
            return new SqlAndParams(base + "AND table_schema = ? ORDER BY ordinal_position",
                    List.of(tableName, schema));
        }
        return new SqlAndParams(base + "ORDER BY ordinal_position",
                List.of(tableName));
    }

    // -------- Function listing (PG / MSSQL only) --------

    private static SqlAndParams postgresListFunctions(String schema, boolean hasSchema,
                                                      Collection<String> systemSchemas) {
        // 정규화된 SQL functional language 함수만(c-extension 제외 X — branchQ 같은 plpgsql/sql 함수 모두 포함).
        // proretset=true 이거나 프로시저 결과로 TABLE을 반환(prorettype=record, proargmodes에 't' 포함)하는 함수까지.
        List<Object> params = new ArrayList<>();
        String sql = "SELECT p.proname AS table_name, n.nspname AS table_schema, 'FUNCTION' AS table_type "
                + "FROM pg_proc p "
                + "JOIN pg_namespace n ON p.pronamespace = n.oid "
                + "WHERE p.prokind = 'f' "
                + "  AND (p.proretset = true OR p.proargmodes IS NOT NULL) "
                + schemaFilter("n.nspname", schema, hasSchema, systemSchemas, params)
                + "ORDER BY n.nspname, p.proname";
        return new SqlAndParams(sql, params);
    }

    private static SqlAndParams mssqlListFunctions(String schema, boolean hasSchema,
                                                   Collection<String> systemSchemas) {
        // 사용자가 schema를 명시한 경우 시스템 스키마도 그대로 노출. 미지정 시에만 시스템 스키마 자동 제외.
        List<Object> params = new ArrayList<>();
        String sql = "SELECT routine_name AS table_name, routine_schema AS table_schema, 'FUNCTION' AS table_type "
                + "FROM information_schema.routines "
                + "WHERE routine_type = 'FUNCTION' AND data_type = 'TABLE' "
                + schemaFilter("routine_schema", schema, hasSchema, systemSchemas, params)
                + "ORDER BY routine_schema, routine_name";
        return new SqlAndParams(sql, params);
    }

    private static String schemaFilter(String column, String schema, boolean hasSchema,
                                       Collection<String> systemSchemas, List<Object> params) {
        if (hasSchema) {
            params.add(schema);
            return "AND " + column + " = ? ";
        }
        // 빈 NOT IN () 은 문법 오류라 제외할 것이 없으면 조건을 뺀다.
        if (systemSchemas == null || systemSchemas.isEmpty()) {
            return "";
        }
        params.addAll(systemSchemas);
        String placeholders = String.join(", ", Collections.nCopies(systemSchemas.size(), "?"));
        return "AND " + column + " NOT IN (" + placeholders + ") ";
    }
}
