package com.daquv.quvi.service.introspection;

import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.dto.introspection.DbSchemaSummaryDto;
import com.daquv.quvi.dto.introspection.DbTableMetadataDto;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.service.sql.JdbcTemplateResolver;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * PostgreSQL / MySQL / MariaDB / MSSQL / DuckDB / Snowflake 공통 — information_schema 표준 카탈로그를 사용.
 * - TABLE/VIEW: information_schema.tables
 * - FUNCTION (table-valued): PG는 pg_proc, MSSQL은 information_schema.routines (data_type='TABLE').
 *   MySQL/MariaDB는 TVF 미지원이라 FUNCTION 단계 생략.
 * - 시스템 스키마(pg_catalog/information_schema 등)는 schema 미지정일 때만 자동 제외.
 *   사용자가 schema를 명시한 경우 그대로 노출 (의도적 조회로 본다).
 * - 코멘트 조회는 방언별로 다르므로(pg_description, INFORMATION_SCHEMA.COLUMNS.COLUMN_COMMENT,
 *   duckdb_columns()) dbType으로 분기.
 */
@Slf4j
@Component
public class InformationSchemaIntrospectionStrategy extends AbstractJdbcIntrospectionStrategy {

    /** schema 미지정 시 listTables 결과(테이블·뷰·함수)에서 제외할 시스템 스키마. */
    private static final Set<String> PG_SYSTEM_SCHEMAS = Set.of("pg_catalog", "information_schema");
    private static final Set<String> REDSHIFT_SYSTEM_SCHEMAS = Set.of("pg_catalog", "information_schema",
            "pg_internal", "pg_automv", "catalog_history");
    private static final Set<String> MYSQL_SYSTEM_SCHEMAS = Set.of("mysql", "performance_schema", "sys", "information_schema");
    private static final Set<String> DUCKDB_SYSTEM_SCHEMAS = Set.of("information_schema", "pg_catalog");
    private static final Set<String> SNOWFLAKE_SYSTEM_SCHEMAS = Set.of("information_schema");
    private static final Set<String> MSSQL_SYSTEM_SCHEMAS = Set.of("sys", "information_schema", "guest", "db_owner",
            "db_accessadmin", "db_securityadmin", "db_ddladmin", "db_backupoperator", "db_datareader",
            "db_datawriter", "db_denydatareader", "db_denydatawriter");

    public InformationSchemaIntrospectionStrategy(JdbcTemplateResolver jdbcTemplateResolver) {
        super(jdbcTemplateResolver);
    }

    @Override
    public Set<DbType> supportedTypes() {
        return Set.of(
                DbType.POSTGRESQL,
                DbType.MYSQL,
                DbType.MARIA,
                DbType.MSSQL,
                DbType.DUCKDB,
                DbType.SNOWFLAKE,
                DbType.REDSHIFT
        );
    }

    @Override
    public String defaultSchema(DbSource conn) {
        return switch (conn.getDbType()) {
            case POSTGRESQL, REDSHIFT -> "public";
            case MSSQL -> "dbo";
            case MYSQL, MARIA -> conn.getDatabaseName();
            // DuckDB 의 databaseName 슬롯은 파일 경로라 schema 이름으로 쓸 수 없다 — 고정 기본값.
            case DUCKDB -> "main";
            default -> null;
        };
    }

    @Override
    protected List<DbTableMetadataDto> fetchTables(Connection jdbc, DbSource conn, String schema) throws SQLException {
        List<DbTableMetadataDto> result = new ArrayList<>();
        result.addAll(fetchTablesAndViews(jdbc, conn, schema));
        result.addAll(fetchFunctions(jdbc, conn, schema));
        return result;
    }

    private List<DbTableMetadataDto> fetchTablesAndViews(Connection jdbc, DbSource conn, String schema) throws SQLException {
        boolean hasSchema = schema != null && !schema.isBlank();
        IntrospectionSqlTemplates.SqlAndParams template =
                IntrospectionSqlTemplates.listTables(schema);
        Set<String> systemSchemas = systemSchemasFor(conn);
        List<DbTableMetadataDto> result = new ArrayList<>();
        try (PreparedStatement ps = jdbc.prepareStatement(template.sql())) {
            for (int i = 0; i < template.params().size(); i++) {
                ps.setString(i + 1, String.valueOf(template.params().get(i)));
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String rawType = rs.getString("table_type");
                    String tableSchema = rs.getString("table_schema");
                    if (!hasSchema && tableSchema != null && systemSchemas.contains(tableSchema.toLowerCase(Locale.ROOT))) {
                        continue;
                    }
                    result.add(DbTableMetadataDto.builder()
                            .tableName(rs.getString("table_name"))
                            .tableSchema(tableSchema)
                            .tableType(rawType)
                            .objectType(DbObjectType.normalize(rawType))
                            .build());
                }
            }
        }
        return result;
    }

    /**
     * 테이블 반환형 함수(TVF) 목록.
     * SQL은 IntrospectionSqlTemplates에서 dialect별로 가져온다.
     * 미지원 dialect(MySQL/MariaDB/Oracle/BigQuery 등)는 template이 null을 반환 → 빈 리스트.
     */
    private List<DbTableMetadataDto> fetchFunctions(Connection jdbc, DbSource conn, String schema) throws SQLException {
        // Redshift 의 함수 카탈로그가 postgres 템플릿 그대로 통하는지 실측 전이다 — 틀리면 테이블 목록까지
        // 같이 실패하므로 함수는 뺀다. 코멘트 조회(pg_description)도 같은 이유로 걸지 않았다.
        if (conn.getDbType() == DbType.REDSHIFT) return List.of();
        IntrospectionSqlTemplates.SqlAndParams template =
                IntrospectionSqlTemplates.listFunctions(conn.resolveDialect(), schema, systemSchemasFor(conn));
        if (template == null) return List.of();
        List<DbTableMetadataDto> result = new ArrayList<>();
        try (PreparedStatement ps = jdbc.prepareStatement(template.sql())) {
            for (int i = 0; i < template.params().size(); i++) {
                ps.setString(i + 1, String.valueOf(template.params().get(i)));
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    result.add(DbTableMetadataDto.builder()
                            .tableName(rs.getString("table_name"))
                            .tableSchema(rs.getString("table_schema"))
                            .tableType("FUNCTION")
                            .objectType(DbObjectType.FUNCTION)
                            .build());
                }
            }
        }
        return result;
    }

    @Override
    protected List<DbSchemaSummaryDto> fetchSchemas(Connection jdbc, DbSource conn) throws SQLException {
        // 목록 화면이 세는 것과 같은 범위(테이블·뷰)다 — 함수는 schema 마다 다른 카탈로그라 세지 않는다.
        return readSchemaCounts(jdbc,
                "SELECT table_schema, COUNT(*) FROM information_schema.tables "
                        + "WHERE table_type IN ('BASE TABLE', 'VIEW') GROUP BY table_schema",
                systemSchemasFor(conn));
    }

    private Set<String> systemSchemasFor(DbSource conn) {
        return switch (conn.getDbType()) {
            case POSTGRESQL -> PG_SYSTEM_SCHEMAS;
            case REDSHIFT -> REDSHIFT_SYSTEM_SCHEMAS;
            case MYSQL, MARIA -> MYSQL_SYSTEM_SCHEMAS;
            case MSSQL -> MSSQL_SYSTEM_SCHEMAS;
            case DUCKDB -> DUCKDB_SYSTEM_SCHEMAS;
            case SNOWFLAKE -> SNOWFLAKE_SYSTEM_SCHEMAS;
            default -> Set.of();
        };
    }

    @Override
    protected List<DbColumnMetadataDto> fetchColumns(Connection jdbc, DbSource conn, String tableName, String schema) throws SQLException {
        List<DbColumnMetadataDto> cols = fetchColumnsFromInformationSchema(jdbc, tableName, schema);
        if (!cols.isEmpty()) {
            return cols;
        }
        // information_schema.columns는 함수 결과 컬럼을 노출하지 않음. fallback으로 함수 정의에서 추출.
        return switch (conn.getDbType()) {
            case POSTGRESQL -> fetchPostgresFunctionColumns(jdbc, tableName, schema);
            case MSSQL -> fetchMssqlFunctionColumns(jdbc, tableName, schema);
            default -> cols; // empty
        };
    }

    private List<DbColumnMetadataDto> fetchColumnsFromInformationSchema(Connection jdbc, String tableName, String schema) throws SQLException {
        // ANSI dialect로 통일 — postgres/mysql/tsql/snowflake 모두 information_schema.columns 형식이 같음.
        IntrospectionSqlTemplates.SqlAndParams template =
                IntrospectionSqlTemplates.listColumns(tableName, schema);
        List<DbColumnMetadataDto> result = new ArrayList<>();
        try (PreparedStatement ps = jdbc.prepareStatement(template.sql())) {
            for (int i = 0; i < template.params().size(); i++) {
                ps.setString(i + 1, String.valueOf(template.params().get(i)));
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String dataType = rs.getString("data_type");
                    result.add(DbColumnMetadataDto.builder()
                            .columnName(rs.getString("column_name"))
                            .dataType(dataType)
                            .mappedType(TypeMapper.mapDbTypeToDataType(dataType))
                            .isNullable("YES".equalsIgnoreCase(rs.getString("is_nullable")))
                            .ordinalPosition(rs.getInt("ordinal_position"))
                            .columnDefault(rs.getString("column_default"))
                            .characterMaxLength(getIntOrNull(rs, "character_maximum_length"))
                            .numericPrecision(getIntOrNull(rs, "numeric_precision"))
                            .numericScale(getIntOrNull(rs, "numeric_scale"))
                            .build());
                }
            }
        }
        return result;
    }

    /**
     * PostgreSQL 함수의 OUT/TABLE 모드 인자를 반환 컬럼으로 추출.
     * proargmodes: 'i'(in), 'o'(out), 'b'(in/out), 'v'(variadic), 't'(table).
     * proallargtypes: 모든 인자의 type oid 배열. proargnames: 이름 배열.
     * proargmodes가 NULL이면 모든 인자가 IN — return columns 없음(scalar function).
     * 동일 schema·name으로 여러 오버로드가 있을 수 있어 가장 인자가 많은 첫 행을 채택.
     */
    private List<DbColumnMetadataDto> fetchPostgresFunctionColumns(Connection jdbc, String functionName, String schema) throws SQLException {
        boolean hasSchema = schema != null && !schema.isBlank();
        String sql = "SELECT p.proargnames, p.proallargtypes, p.proargmodes, p.prorettype, "
                + "       pg_catalog.format_type(p.prorettype, NULL) AS scalar_return_type "
                + "FROM pg_proc p "
                + "JOIN pg_namespace n ON p.pronamespace = n.oid "
                + "WHERE p.proname = ? "
                + (hasSchema ? "  AND n.nspname = ? " : "")
                + "ORDER BY COALESCE(array_length(p.proallargtypes, 1), 0) DESC, p.oid "
                + "LIMIT 1";
        List<DbColumnMetadataDto> result = new ArrayList<>();
        try (PreparedStatement ps = jdbc.prepareStatement(sql)) {
            ps.setString(1, functionName);
            if (hasSchema) {
                ps.setString(2, schema);
            }
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return result;
                }
                String[] names = readStringArray(rs, "proargnames");
                String[] modes = readStringArray(rs, "proargmodes");
                Long[] typeOids = readLongArray(rs, "proallargtypes");

                if (modes == null || typeOids == null) {
                    return result;
                }
                int ordinal = 1;
                for (int i = 0; i < modes.length; i++) {
                    String mode = modes[i];
                    if (!"o".equals(mode) && !"t".equals(mode) && !"b".equals(mode)) {
                        continue;
                    }
                    String name = (names != null && i < names.length && names[i] != null && !names[i].isBlank())
                            ? names[i]
                            : ("column" + ordinal);
                    String dataType = formatPgType(jdbc, typeOids[i]);
                    result.add(DbColumnMetadataDto.builder()
                            .columnName(name)
                            .dataType(dataType)
                            .mappedType(TypeMapper.mapDbTypeToDataType(dataType))
                            .isNullable(true)
                            .ordinalPosition(ordinal++)
                            .build());
                }
            }
        }
        if (result.isEmpty()) {
            log.debug("PostgreSQL function '{}' has no OUT/TABLE columns — likely scalar return.", functionName);
        }
        return result;
    }

    private String formatPgType(Connection jdbc, Long oid) throws SQLException {
        if (oid == null) return null;
        try (PreparedStatement ps = jdbc.prepareStatement("SELECT pg_catalog.format_type(?, NULL)")) {
            ps.setLong(1, oid);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    private String[] readStringArray(ResultSet rs, String col) throws SQLException {
        Array arr = rs.getArray(col);
        if (arr == null) return null;
        try {
            Object raw = arr.getArray();
            if (raw instanceof String[] s) return s;
            if (raw instanceof Object[] o) {
                String[] out = new String[o.length];
                for (int i = 0; i < o.length; i++) out[i] = o[i] != null ? o[i].toString() : null;
                return out;
            }
        } finally {
            arr.free();
        }
        return null;
    }

    private Long[] readLongArray(ResultSet rs, String col) throws SQLException {
        Array arr = rs.getArray(col);
        if (arr == null) return null;
        try {
            Object raw = arr.getArray();
            if (raw instanceof Long[] l) return l;
            if (raw instanceof Object[] o) {
                Long[] out = new Long[o.length];
                for (int i = 0; i < o.length; i++) {
                    if (o[i] == null) out[i] = null;
                    else if (o[i] instanceof Number n) out[i] = n.longValue();
                    else out[i] = Long.parseLong(o[i].toString());
                }
                return out;
            }
        } finally {
            arr.free();
        }
        return null;
    }

    /**
     * MSSQL TVF 결과 컬럼은 information_schema.routine_columns에 노출됨.
     */
    private List<DbColumnMetadataDto> fetchMssqlFunctionColumns(Connection jdbc, String functionName, String schema) throws SQLException {
        boolean hasSchema = schema != null && !schema.isBlank();
        String sql = "SELECT column_name, data_type, is_nullable, ordinal_position, "
                + "       character_maximum_length, numeric_precision, numeric_scale "
                + "FROM information_schema.routine_columns WHERE table_name = ? "
                + (hasSchema ? "AND table_schema = ? " : "")
                + "ORDER BY ordinal_position";
        List<DbColumnMetadataDto> result = new ArrayList<>();
        try (PreparedStatement ps = jdbc.prepareStatement(sql)) {
            ps.setString(1, functionName);
            if (hasSchema) {
                ps.setString(2, schema);
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String dataType = rs.getString("data_type");
                    result.add(DbColumnMetadataDto.builder()
                            .columnName(rs.getString("column_name"))
                            .dataType(dataType)
                            .mappedType(TypeMapper.mapDbTypeToDataType(dataType))
                            .isNullable("YES".equalsIgnoreCase(rs.getString("is_nullable")))
                            .ordinalPosition(rs.getInt("ordinal_position"))
                            .characterMaxLength(getIntOrNull(rs, "character_maximum_length"))
                            .numericPrecision(getIntOrNull(rs, "numeric_precision"))
                            .numericScale(getIntOrNull(rs, "numeric_scale"))
                            .build());
                }
            }
        }
        return result;
    }

    @Override
    protected void populateColumnComments(Connection jdbc, DbSource conn,
                                          String tableName, String schema,
                                          List<DbColumnMetadataDto> columns) {
        if (columns.isEmpty()) return;
        try {
            Map<String, String> comments = switch (conn.getDbType()) {
                case MYSQL, MARIA -> fetchCommentsMySQL(jdbc, tableName, schema);
                case POSTGRESQL -> fetchCommentsPostgreSQL(jdbc, tableName, schema);
                case MSSQL -> fetchCommentsMSSQL(jdbc, tableName, schema);
                case DUCKDB -> fetchCommentsDuckDB(jdbc, tableName, schema);
                case SNOWFLAKE -> fetchCommentsSnowflake(jdbc, tableName, schema);
                default -> Map.of();
            };
            for (DbColumnMetadataDto col : columns) {
                String comment = comments.get(col.getColumnName().toLowerCase(Locale.ROOT));
                if (comment != null && !comment.isBlank()) {
                    col.setComment(comment);
                }
            }
        } catch (Exception e) {
            columnCommentsUnread(conn, schema, tableName, columns, e);
        }
    }

    private Map<String, String> fetchCommentsMySQL(Connection jdbc, String tableName, String schema) throws SQLException {
        boolean hasSchema = schema != null && !schema.isBlank();
        String sql = "SELECT COLUMN_NAME, COLUMN_COMMENT FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_NAME = ? "
                + (hasSchema ? "AND TABLE_SCHEMA = ? " : "")
                + "AND COLUMN_COMMENT IS NOT NULL AND COLUMN_COMMENT <> ''";
        return readNameComments(jdbc, sql, hasSchema ? List.of(tableName, schema) : List.of(tableName),
                "COLUMN_NAME", "COLUMN_COMMENT");
    }

    private Map<String, String> fetchCommentsSnowflake(Connection jdbc, String tableName, String schema) throws SQLException {
        boolean hasSchema = schema != null && !schema.isBlank();
        String sql = "SELECT column_name, comment FROM information_schema.columns WHERE table_name = ? "
                + (hasSchema ? "AND table_schema = ? " : "")
                + "AND comment IS NOT NULL";
        return readNameComments(jdbc, sql, hasSchema ? List.of(tableName, schema) : List.of(tableName),
                "column_name", "comment");
    }

    /**
     * DuckDB 코멘트는 information_schema 에 없고 {@code duckdb_columns()} 테이블 함수에만 노출된다.
     */
    private Map<String, String> fetchCommentsDuckDB(Connection jdbc, String tableName, String schema) throws SQLException {
        boolean hasSchema = schema != null && !schema.isBlank();
        String sql = "SELECT column_name, comment FROM duckdb_columns() WHERE table_name = ? "
                + (hasSchema ? "AND schema_name = ? " : "")
                + "AND comment IS NOT NULL";
        return readNameComments(jdbc, sql, hasSchema ? List.of(tableName, schema) : List.of(tableName),
                "column_name", "comment");
    }

    /**
     * 코멘트는 sys.extended_properties(name='MS_Description', class=1)에 저장됨.
     * sys.tables는 view를 제외하므로 sys.objects(type IN 'U','V')로 테이블+뷰를 모두 커버한다.
     * TVF는 information_schema.routine_columns에 코멘트 컬럼이 없어 자연스럽게 제외됨.
     */
    private Map<String, String> fetchCommentsMSSQL(Connection jdbc, String tableName, String schema) throws SQLException {
        boolean hasSchema = schema != null && !schema.isBlank();
        String sql = "SELECT c.name AS column_name, CAST(ep.value AS NVARCHAR(MAX)) AS column_comment "
                + "FROM sys.columns c "
                + "JOIN sys.objects o ON c.object_id = o.object_id "
                + "JOIN sys.schemas s ON o.schema_id = s.schema_id "
                + "JOIN sys.extended_properties ep "
                + "       ON ep.major_id = c.object_id "
                + "      AND ep.minor_id = c.column_id "
                + "      AND ep.name = 'MS_Description' "
                + "      AND ep.class = 1 "
                + "WHERE o.name = ? AND o.type IN ('U', 'V') "
                + (hasSchema ? "AND s.name = ?" : "");
        return readNameComments(jdbc, sql, hasSchema ? List.of(tableName, schema) : List.of(tableName),
                "column_name", "column_comment");
    }

    @Override
    protected void populateTableComments(Connection jdbc, DbSource conn, String schema,
                                         List<DbTableMetadataDto> tables) {
        if (tables.isEmpty()) return;
        // 함수는 코멘트 대상이 아님. tableSchema 미설정 행은 안전하게 스킵.
        Map<String, List<DbTableMetadataDto>> bySchema = new HashMap<>();
        for (DbTableMetadataDto t : tables) {
            if ("FUNCTION".equalsIgnoreCase(t.getObjectType())) continue;
            if (t.getTableSchema() == null || t.getTableSchema().isBlank()) continue;
            bySchema.computeIfAbsent(t.getTableSchema(), k -> new ArrayList<>()).add(t);
        }
        if (bySchema.isEmpty()) return;
        try {
            for (Map.Entry<String, List<DbTableMetadataDto>> e : bySchema.entrySet()) {
                String schemaName = e.getKey();
                Map<String, String> comments = switch (conn.getDbType()) {
                    case MYSQL, MARIA -> fetchTableCommentsMySQL(jdbc, schemaName);
                    case POSTGRESQL -> fetchTableCommentsPostgreSQL(jdbc, schemaName);
                    case MSSQL -> fetchTableCommentsMSSQL(jdbc, schemaName);
                    case DUCKDB -> fetchTableCommentsDuckDB(jdbc, schemaName);
                    default -> Map.of();
                };
                for (DbTableMetadataDto t : e.getValue()) {
                    String c = comments.get(t.getTableName().toLowerCase(Locale.ROOT));
                    if (c != null && !c.isBlank()) {
                        t.setComment(c);
                    }
                }
            }
        } catch (Exception ex) {
            tableCommentsUnread(conn, schema, tables, ex);
        }
    }

    /**
     * MySQL/MariaDB: INFORMATION_SCHEMA.TABLES.TABLE_COMMENT.
     * 뷰의 경우 'VIEW'가 들어있는 케이스가 있어 명시적으로 제외.
     */
    private Map<String, String> fetchTableCommentsMySQL(Connection jdbc, String schema) throws SQLException {
        String sql = "SELECT TABLE_NAME, TABLE_COMMENT FROM INFORMATION_SCHEMA.TABLES "
                + "WHERE TABLE_SCHEMA = ? "
                + "AND TABLE_COMMENT IS NOT NULL AND TABLE_COMMENT <> '' AND TABLE_COMMENT <> 'VIEW'";
        return readNameComments(jdbc, sql, List.of(schema), "TABLE_NAME", "TABLE_COMMENT");
    }

    /** DuckDB: 컬럼 코멘트와 마찬가지로 {@code duckdb_tables()} 테이블 함수에만 노출된다. */
    private Map<String, String> fetchTableCommentsDuckDB(Connection jdbc, String schema) throws SQLException {
        String sql = "SELECT table_name, comment FROM duckdb_tables() "
                + "WHERE schema_name = ? AND comment IS NOT NULL";
        return readNameComments(jdbc, sql, List.of(schema), "table_name", "comment");
    }

    /**
     * PostgreSQL: pg_description의 objsubid=0이 relation 자체에 대한 코멘트 (>0은 컬럼).
     * pg_class.relkind으로 table/view/materialized view/foreign table/partitioned table을 모두 포함.
     */
    private Map<String, String> fetchTableCommentsPostgreSQL(Connection jdbc, String schema) throws SQLException {
        String sql = "SELECT c.relname AS table_name, d.description AS table_comment "
                + "FROM pg_class c "
                + "JOIN pg_namespace n ON c.relnamespace = n.oid "
                + "JOIN pg_description d ON d.objoid = c.oid AND d.objsubid = 0 "
                + "WHERE n.nspname = ? "
                + "AND c.relkind IN ('r', 'v', 'm', 'f', 'p') "
                + "AND d.description IS NOT NULL";
        return readNameComments(jdbc, sql, List.of(schema), "table_name", "table_comment");
    }

    /**
     * MSSQL: sys.extended_properties에서 minor_id=0이 테이블 레벨 (>0은 컬럼).
     * class=1(OBJECT_OR_COLUMN). type IN ('U','V')으로 user table + view 커버. TVF는 fetchTables에서 별도로 추가되므로 여기선 제외됨.
     */
    private Map<String, String> fetchTableCommentsMSSQL(Connection jdbc, String schema) throws SQLException {
        String sql = "SELECT o.name AS table_name, CAST(ep.value AS NVARCHAR(MAX)) AS table_comment "
                + "FROM sys.objects o "
                + "JOIN sys.schemas s ON o.schema_id = s.schema_id "
                + "JOIN sys.extended_properties ep "
                + "       ON ep.major_id = o.object_id "
                + "      AND ep.minor_id = 0 "
                + "      AND ep.name = 'MS_Description' "
                + "      AND ep.class = 1 "
                + "WHERE s.name = ? AND o.type IN ('U', 'V')";
        return readNameComments(jdbc, sql, List.of(schema), "table_name", "table_comment");
    }

    private Map<String, String> fetchCommentsPostgreSQL(Connection jdbc, String tableName, String schema) throws SQLException {
        // schema blank 방어는 caller 쪽에서 defaultSchema("public")로 이미 처리되지만, nullable일 수 있어 한 번 더 확인.
        String nsp = (schema != null && !schema.isBlank()) ? schema : "public";
        String sql = "SELECT a.attname AS column_name, d.description AS column_comment "
                + "FROM pg_attribute a "
                + "JOIN pg_class c ON a.attrelid = c.oid "
                + "JOIN pg_namespace n ON c.relnamespace = n.oid "
                + "LEFT JOIN pg_description d ON d.objoid = c.oid AND d.objsubid = a.attnum "
                + "WHERE c.relname = ? AND n.nspname = ? AND a.attnum > 0 AND NOT a.attisdropped "
                + "AND d.description IS NOT NULL";
        return readNameComments(jdbc, sql, List.of(tableName, nsp), "column_name", "column_comment");
    }
}
