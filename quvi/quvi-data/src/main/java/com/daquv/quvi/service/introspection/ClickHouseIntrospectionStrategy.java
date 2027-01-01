package com.daquv.quvi.service.introspection;

import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.dto.introspection.DbSchemaSummaryDto;
import com.daquv.quvi.dto.introspection.DbTableMetadataDto;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.service.sql.JdbcTemplateResolver;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * ClickHouse 방언 introspection — {@code information_schema} 가 아니라 {@code system.*} 를 읽는다.
 *
 * <p>ClickHouse 에도 information_schema 뷰가 있지만 열 자체가 ANSI 와 어긋난다: {@code is_nullable}
 * 이 'YES'/'NO' 가 아니라 UInt8 이라, ANSI 경로에 태우면 <b>모든 컬럼이 NOT NULL 로 조용히
 * 읽힌다</b>. system.columns 는 타입 문자열을 그대로 주므로 {@code Nullable(...)} 래퍼에서 판정한다.
 *
 * <p>층이 database 하나뿐이다 — 여기서 schema 는 곧 database 이고 catalog 축이 따로 없다.
 */
@Component
public class ClickHouseIntrospectionStrategy extends AbstractJdbcIntrospectionStrategy {

    /** schema 미지정 시 목록에서 뺄 시스템 database. 대소문자 두 이름이 실제로 둘 다 존재한다. */
    private static final String SYSTEM_DATABASES = "'system', 'information_schema', 'INFORMATION_SCHEMA'";

    public ClickHouseIntrospectionStrategy(JdbcTemplateResolver jdbcTemplateResolver) {
        super(jdbcTemplateResolver);
    }

    @Override
    public Set<DbType> supportedTypes() {
        return Set.of(DbType.CLICKHOUSE);
    }

    @Override
    public String defaultSchema(DbSource conn) {
        // database 슬롯이 곧 스키마다(MySQL 과 같은 규칙) — URL 이 이미 그 database 로 붙는다.
        return conn.getDatabaseName();
    }

    @Override
    protected List<DbTableMetadataDto> fetchTables(Connection jdbc, DbSource conn, String schema) throws SQLException {
        boolean hasSchema = schema != null && !schema.isBlank();
        // engine 이 곧 객체 종류다 — View/MaterializedView/LiveView/WindowView 가 전부 'View' 로 끝난다.
        String sql = "SELECT name AS table_name, database AS table_schema, "
                + "       if(engine LIKE '%View', 'VIEW', 'BASE TABLE') AS table_type, total_rows "
                + "FROM system.tables "
                + (hasSchema
                        ? "WHERE database = ? "
                        : "WHERE database NOT IN (" + SYSTEM_DATABASES + ") ")
                + "ORDER BY database, name";
        List<DbTableMetadataDto> result = new ArrayList<>();
        try (PreparedStatement ps = jdbc.prepareStatement(sql)) {
            if (hasSchema) {
                ps.setString(1, schema);
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String rawType = rs.getString("table_type");
                    result.add(DbTableMetadataDto.builder()
                            .tableName(rs.getString("table_name"))
                            .tableSchema(rs.getString("table_schema"))
                            .tableType(rawType)
                            .objectType(DbObjectType.normalize(rawType))
                            .rowCount(rs.getObject("total_rows") != null ? rs.getLong("total_rows") : null)
                            .build());
                }
            }
        }
        return result;
    }

    @Override
    protected List<DbSchemaSummaryDto> fetchSchemas(Connection jdbc, DbSource conn) throws SQLException {
        return readSchemaCounts(jdbc,
                "SELECT database, COUNT(*) FROM system.tables "
                        + "WHERE database NOT IN (" + SYSTEM_DATABASES + ") GROUP BY database",
                Set.of());
    }

    @Override
    protected List<DbColumnMetadataDto> fetchColumns(Connection jdbc, DbSource conn, String tableName, String schema) throws SQLException {
        boolean hasSchema = schema != null && !schema.isBlank();
        String sql = "SELECT name AS column_name, type AS data_type, position AS ordinal_position, "
                + "       default_expression AS column_default, numeric_precision, numeric_scale "
                + "FROM system.columns WHERE table = ? "
                + (hasSchema ? "AND database = ? " : "AND database = currentDatabase() ")
                + "ORDER BY position";
        List<DbColumnMetadataDto> result = new ArrayList<>();
        try (PreparedStatement ps = jdbc.prepareStatement(sql)) {
            ps.setString(1, tableName);
            if (hasSchema) {
                ps.setString(2, schema);
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String dataType = rs.getString("data_type");
                    String columnDefault = rs.getString("column_default");
                    result.add(DbColumnMetadataDto.builder()
                            .columnName(rs.getString("column_name"))
                            .dataType(dataType)
                            .mappedType(TypeMapper.mapDbTypeToDataType(coreType(dataType)))
                            .isNullable(isNullableType(dataType))
                            .ordinalPosition(getIntOrNull(rs, "ordinal_position"))
                            // 기본값 없는 컬럼은 빈 문자열이 온다 — null 과 구분되지 않게 접는다.
                            .columnDefault(columnDefault == null || columnDefault.isBlank() ? null : columnDefault)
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
        boolean hasSchema = schema != null && !schema.isBlank();
        String sql = "SELECT name, comment FROM system.columns WHERE table = ? "
                + (hasSchema ? "AND database = ? " : "AND database = currentDatabase() ")
                + "AND comment != ''";
        try {
            Map<String, String> comments = readNameComments(jdbc, sql,
                    hasSchema ? List.of(tableName, schema) : List.of(tableName), "name", "comment");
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

    @Override
    protected void populateTableComments(Connection jdbc, DbSource conn, String schema,
                                         List<DbTableMetadataDto> tables) {
        if (tables.isEmpty()) return;
        try {
            Map<String, String> comments = new LinkedHashMap<>();
            // 한 번에 훑고 database.table 로 키를 잡는다 — 목록이 여러 database 를 걸칠 수 있다.
            try (PreparedStatement ps = jdbc.prepareStatement(
                    "SELECT database, name, comment FROM system.tables WHERE comment != ''")) {
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        comments.put((rs.getString("database") + "." + rs.getString("name")).toLowerCase(Locale.ROOT),
                                rs.getString("comment"));
                    }
                }
            }
            for (DbTableMetadataDto t : tables) {
                if (t.getTableSchema() == null || t.getTableName() == null) continue;
                String c = comments.get((t.getTableSchema() + "." + t.getTableName()).toLowerCase(Locale.ROOT));
                if (c != null && !c.isBlank()) {
                    t.setComment(c);
                }
            }
        } catch (Exception e) {
            tableCommentsUnread(conn, schema, tables, e);
        }
    }

    /**
     * 타입 매핑에 쓸 알맹이 타입. {@code LowCardinality} 는 저장 방식이고 {@code Nullable} 은 null 허용
     * 표시라, 둘 다 벗겨야 {@code Nullable(DateTime)} 이 datetime 으로 읽힌다(안 벗기면 varchar 로 떨어진다).
     */
    static String coreType(String type) {
        String t = type == null ? "" : type.trim();
        boolean peeled = true;
        while (peeled) {
            peeled = false;
            for (String wrapper : new String[] {"Nullable(", "LowCardinality("}) {
                if (t.regionMatches(true, 0, wrapper, 0, wrapper.length()) && t.endsWith(")")) {
                    t = t.substring(wrapper.length(), t.length() - 1).trim();
                    peeled = true;
                }
            }
        }
        return t;
    }

    /**
     * 컬럼 자신이 null 을 받는지. {@code Array(Nullable(Int32))} 처럼 안쪽에만 Nullable 이 있는 타입은
     * 컬럼 자체가 null 이 될 수 없으므로 <b>맨 바깥</b>만 본다(LowCardinality 는 벗기고 본다).
     */
    static boolean isNullableType(String type) {
        String t = type == null ? "" : type.trim();
        while (t.regionMatches(true, 0, "LowCardinality(", 0, 15) && t.endsWith(")")) {
            t = t.substring(15, t.length() - 1).trim();
        }
        return t.regionMatches(true, 0, "Nullable(", 0, 9);
    }
}
