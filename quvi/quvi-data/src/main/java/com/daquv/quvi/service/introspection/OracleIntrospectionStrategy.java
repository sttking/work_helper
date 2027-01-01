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
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Oracle 방언 introspection.
 * - TABLE: all_tables/user_tables
 * - VIEW: all_views/user_views
 * - FUNCTION: all_objects/user_objects (object_type='FUNCTION'). pipelined 함수까지 포함.
 *   결과 컬럼은 ALL_ARGUMENTS의 OUT/IN_OUT 인자에서 추출 (DATA_LEVEL>0이면 컬렉션 element 컬럼).
 * - 시스템 owner는 schema 미지정일 때만 자동 제외.
 */
@Component
public class OracleIntrospectionStrategy extends AbstractJdbcIntrospectionStrategy {

    /** schema 미지정 + ALL_TABLES 폴백이 있을 때 제외할 Oracle 시스템 owner 목록. */
    private static final Set<String> SYSTEM_OWNERS = Set.of(
            "SYS", "SYSTEM", "MDSYS", "OUTLN", "DBSNMP", "ORDSYS", "ORDDATA", "CTXSYS",
            "XDB", "WMSYS", "ANONYMOUS", "APPQOSSYS", "GSMADMIN_INTERNAL", "OJVMSYS",
            "OLAPSYS", "ORDPLUGINS", "SI_INFORMTN_SCHEMA", "DIP", "AUDSYS", "GSMUSER",
            "REMOTE_SCHEDULER_AGENT", "DVSYS", "DVF", "LBACSYS", "PUBLIC", "EXFSYS",
            "FLOWS_FILES", "APEX_PUBLIC_USER", "GGSYS", "DBSFWUSER", "ORACLE_OCM",
            "SYS$UMF", "XS$NULL"
    );
    private static final Set<String> SYSTEM_OWNERS_LOWER = SYSTEM_OWNERS.stream()
            .map(s -> s.toLowerCase(Locale.ROOT)).collect(Collectors.toUnmodifiableSet());

    public OracleIntrospectionStrategy(JdbcTemplateResolver jdbcTemplateResolver) {
        super(jdbcTemplateResolver);
    }

    @Override
    public Set<DbType> supportedTypes() {
        // Tibero 는 Oracle 사전 뷰(all_tables·all_objects 등)가 그대로 통한다고 보고 같은 전략을 쓴다 — 실측 전.
        return Set.of(DbType.ORACLE, DbType.TIBERO);
    }

    @Override
    public String defaultSchema(DbSource conn) {
        // Oracle은 schemaName도 databaseName도 default로 쓰지 않음.
        // 필요 시 user(db_user_id)를 owner로 매핑하는 기능은 별도 결정 후 추가.
        return null;
    }

    @Override
    protected List<DbTableMetadataDto> fetchTables(Connection jdbc, DbSource conn, String schema) throws SQLException {
        boolean hasSchema = schema != null && !schema.isBlank();
        List<DbTableMetadataDto> result = new ArrayList<>();
        result.addAll(firstHit(schema, null, (o, n) -> fetchOracleTables(jdbc, o), List::isEmpty));
        result.addAll(firstHit(schema, null, (o, n) -> fetchOracleViews(jdbc, o), List::isEmpty));
        result.addAll(firstHit(schema, null, (o, n) -> fetchOracleFunctions(jdbc, o), List::isEmpty));
        if (!hasSchema) {
            // schema 미지정은 user_* 를 읽어 owner 가 접속 계정 하나뿐이다 — 접속 계정이 시스템 owner 일 때만 걸러진다.
            result.removeIf(t -> t.getTableSchema() != null && SYSTEM_OWNERS.contains(t.getTableSchema().toUpperCase(Locale.ROOT)));
        }
        return result;
    }

    @Override
    protected List<DbSchemaSummaryDto> fetchSchemas(Connection jdbc, DbSource conn) throws SQLException {
        // all_objects 는 이 계정이 권한을 가진 객체만 낸다 — 그 owner 가 곧 "열어 볼 수 있는 schema" 다.
        return readSchemaCounts(jdbc,
                "SELECT owner, COUNT(*) FROM all_objects WHERE object_type IN ('TABLE', 'VIEW') GROUP BY owner",
                SYSTEM_OWNERS_LOWER);
    }

    private List<DbTableMetadataDto> fetchOracleTables(Connection jdbc, String schema) throws SQLException {
        boolean hasSchema = schema != null && !schema.isBlank();
        // user_tables에는 owner 컬럼이 없어 USER 함수로 대체.
        // 휴지통의 drop 된 테이블(BIN$...)은 이름으로 거른다 — dropped 컬럼은 Tibero 에서 실측 전이라 쓰지 않는다.
        String sql = hasSchema
                ? "SELECT table_name, owner, num_rows FROM all_tables WHERE owner = ? "
                    + "AND table_name NOT LIKE 'BIN$%'"
                : "SELECT table_name, USER AS owner, num_rows FROM user_tables "
                    + "WHERE table_name NOT LIKE 'BIN$%'";
        List<DbTableMetadataDto> result = new ArrayList<>();
        try (PreparedStatement ps = jdbc.prepareStatement(sql)) {
            if (hasSchema) {
                ps.setString(1, schema);
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    result.add(DbTableMetadataDto.builder()
                            .tableName(rs.getString("table_name"))
                            .tableSchema(rs.getString("owner"))
                            .tableType("TABLE")
                            .objectType(DbObjectType.TABLE)
                            .rowCount(rs.getObject("num_rows") != null ? rs.getLong("num_rows") : null)
                            .build());
                }
            }
        }
        return result;
    }

    private List<DbTableMetadataDto> fetchOracleViews(Connection jdbc, String schema) throws SQLException {
        boolean hasSchema = schema != null && !schema.isBlank();
        String sql = hasSchema
                ? "SELECT view_name, owner FROM all_views WHERE owner = ?"
                : "SELECT view_name, USER AS owner FROM user_views";
        List<DbTableMetadataDto> result = new ArrayList<>();
        try (PreparedStatement ps = jdbc.prepareStatement(sql)) {
            if (hasSchema) {
                ps.setString(1, schema);
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    result.add(DbTableMetadataDto.builder()
                            .tableName(rs.getString("view_name"))
                            .tableSchema(rs.getString("owner"))
                            .tableType("VIEW")
                            .objectType(DbObjectType.VIEW)
                            .build());
                }
            }
        }
        return result;
    }

    private List<DbTableMetadataDto> fetchOracleFunctions(Connection jdbc, String schema) throws SQLException {
        boolean hasSchema = schema != null && !schema.isBlank();
        // 패키지 안 함수는 다 잡을 필요 없음 — top-level FUNCTION만 (object_type='FUNCTION'). status='VALID'.
        String sql = hasSchema
                ? "SELECT object_name, owner FROM all_objects "
                    + "WHERE object_type = 'FUNCTION' AND status = 'VALID' AND owner = ?"
                : "SELECT object_name, USER AS owner FROM user_objects "
                    + "WHERE object_type = 'FUNCTION' AND status = 'VALID'";
        List<DbTableMetadataDto> result = new ArrayList<>();
        try (PreparedStatement ps = jdbc.prepareStatement(sql)) {
            if (hasSchema) {
                ps.setString(1, schema);
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    result.add(DbTableMetadataDto.builder()
                            .tableName(rs.getString("object_name"))
                            .tableSchema(rs.getString("owner"))
                            .tableType("FUNCTION")
                            .objectType(DbObjectType.FUNCTION)
                            .build());
                }
            }
        }
        return result;
    }

    @Override
    protected List<DbColumnMetadataDto> fetchColumns(Connection jdbc, DbSource conn, String tableName, String schema) throws SQLException {
        // 1순위: all_tab_columns에서 컬럼이 잡히면 TABLE/VIEW
        List<DbColumnMetadataDto> cols = firstHit(schema, tableName,
                (o, n) -> fetchTableColumns(jdbc, n, o), List::isEmpty);
        if (!cols.isEmpty()) {
            return cols;
        }
        // 2순위: 함수 결과 컬럼 (pipelined 함수의 element type 속성 또는 OUT 인자)
        return firstHit(schema, tableName, (o, n) -> fetchFunctionColumns(jdbc, n, o), List::isEmpty);
    }

    /**
     * 사전 뷰의 이름은 따옴표로 만든 소문자·혼합 대소문자를 그대로 담는다. 받은 이름 그대로 먼저 찾고,
     * 비었을 때만 대문자로 다시 찾는다 — 처음부터 UPPER 로 접으면 목록에 나온 "Orders" 를 열 수 없다.
     * name 이 null 이면 owner 만 후보로 돈다.
     */
    private static <R> R firstHit(String owner, String name, NameLookup<R> lookup, Predicate<R> isEmpty)
            throws SQLException {
        R last = null;
        for (String o : nameCandidates(owner)) {
            for (String n : nameCandidates(name)) {
                last = lookup.run(o, n);
                if (!isEmpty.test(last)) {
                    return last;
                }
            }
        }
        return last;
    }

    private static List<String> nameCandidates(String name) {
        if (name == null || name.isBlank()) {
            return Collections.singletonList(name);
        }
        String upper = name.toUpperCase(Locale.ROOT);
        return upper.equals(name) ? List.of(name) : List.of(name, upper);
    }

    @FunctionalInterface
    private interface NameLookup<R> {
        R run(String owner, String name) throws SQLException;
    }

    private List<DbColumnMetadataDto> fetchTableColumns(Connection jdbc, String tableName, String schema) throws SQLException {
        boolean hasSchema = schema != null && !schema.isBlank();
        // data_default는 Oracle LONG 타입. JDBC는 LONG을 SELECT 순서대로 가장 먼저 읽어야 ORA-17027을 피함.
        String sql = "SELECT data_default, column_name, data_type, nullable, column_id, "
                + "char_length, data_precision, data_scale "
                + (hasSchema
                        ? "FROM all_tab_columns WHERE owner = ? AND table_name = ? "
                        : "FROM user_tab_columns WHERE table_name = ? ")
                + "ORDER BY column_id";
        List<DbColumnMetadataDto> result = new ArrayList<>();
        try (PreparedStatement ps = jdbc.prepareStatement(sql)) {
            if (hasSchema) {
                ps.setString(1, schema);
                ps.setString(2, tableName);
            } else {
                ps.setString(1, tableName);
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String columnDefault = rs.getString("data_default"); // LONG: 반드시 제일 먼저
                    String dataType = rs.getString("data_type");
                    Integer precision = getIntOrNull(rs, "data_precision");
                    Integer scale = getIntOrNull(rs, "data_scale");
                    String fullType = buildOracleFullType(dataType, precision, scale);
                    result.add(DbColumnMetadataDto.builder()
                            .columnName(rs.getString("column_name"))
                            .dataType(dataType)
                            .mappedType(TypeMapper.mapDbTypeToDataType(fullType))
                            .isNullable("Y".equalsIgnoreCase(rs.getString("nullable")))
                            .ordinalPosition(getIntOrNull(rs, "column_id"))
                            .columnDefault(columnDefault)
                            .characterMaxLength(getIntOrNull(rs, "char_length"))
                            .numericPrecision(precision)
                            .numericScale(scale)
                            .build());
                }
            }
        }
        return result;
    }

    /**
     * 함수 결과 컬럼 추출.
     * 1) pipelined 함수: ALL_ARGUMENTS에서 POSITION=0(return) row의 TYPE_NAME → ALL_TYPE_ATTRS의 element 속성.
     *    또는 DATA_LEVEL>0인 row들이 element 속성을 직접 나열.
     * 2) OUT 인자 함수: IN_OUT='OUT' or 'IN/OUT' 인자 목록.
     * 두 케이스를 합쳐 반환. 동일 함수 오버로드는 SUBPROGRAM_ID=0(top-level)만 채택.
     */
    private List<DbColumnMetadataDto> fetchFunctionColumns(Connection jdbc, String functionName, String schema) throws SQLException {
        boolean hasSchema = schema != null && !schema.isBlank();
        String sql = "SELECT argument_name, data_type, in_out, position, data_level, "
                + "       data_length, data_precision, data_scale, type_name "
                + (hasSchema
                        ? "FROM all_arguments WHERE owner = ? AND object_name = ? "
                        : "FROM user_arguments WHERE object_name = ? ")
                + "  AND subprogram_id = 0 AND package_name IS NULL "
                + "ORDER BY data_level, sequence";
        List<DbColumnMetadataDto> result = new ArrayList<>();
        String returnElementType = null;
        int ordinal = 1;
        try (PreparedStatement ps = jdbc.prepareStatement(sql)) {
            if (hasSchema) {
                ps.setString(1, schema);
                ps.setString(2, functionName);
            } else {
                ps.setString(1, functionName);
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    int dataLevel = rs.getInt("data_level");
                    int position = rs.getInt("position");
                    String inOut = rs.getString("in_out");
                    String name = rs.getString("argument_name");
                    String dataType = rs.getString("data_type");
                    String typeName = rs.getString("type_name");

                    if (dataLevel == 0 && position == 0) {
                        // return type row — pipelined 함수면 type_name이 element type
                        returnElementType = typeName;
                        continue;
                    }
                    if (dataLevel == 0 && !"OUT".equalsIgnoreCase(inOut) && !"IN/OUT".equalsIgnoreCase(inOut)) {
                        continue; // IN 인자는 결과 컬럼 아님
                    }
                    if (dataLevel > 0 && (name == null || name.isBlank())) {
                        continue; // 익명 nested type — 컬럼화 불가
                    }
                    result.add(buildColumnFromArgument(name, dataType, ordinal++, rs));
                }
            }
        }
        // ALL_ARGUMENTS에 element가 안 잡히면 ALL_TYPE_ATTRS로 폴백
        if (result.isEmpty() && returnElementType != null) {
            String elementType = returnElementType;
            result.addAll(firstHit(schema, elementType, (o, n) -> fetchTypeAttrs(jdbc, n, o), List::isEmpty));
        }
        return result;
    }

    private DbColumnMetadataDto buildColumnFromArgument(String name, String dataType, int ordinal, ResultSet rs) throws SQLException {
        Integer precision = getIntOrNull(rs, "data_precision");
        Integer scale = getIntOrNull(rs, "data_scale");
        String fullType = buildOracleFullType(dataType, precision, scale);
        return DbColumnMetadataDto.builder()
                .columnName(name)
                .dataType(dataType)
                .mappedType(TypeMapper.mapDbTypeToDataType(fullType))
                .isNullable(true)
                .ordinalPosition(ordinal)
                .characterMaxLength(getIntOrNull(rs, "data_length"))
                .numericPrecision(precision)
                .numericScale(scale)
                .build();
    }

    /**
     * pipelined 함수의 element type이 사용자 정의 OBJECT/RECORD 타입일 때 그 속성을 컬럼으로 풀어준다.
     */
    private List<DbColumnMetadataDto> fetchTypeAttrs(Connection jdbc, String typeName, String schema) throws SQLException {
        boolean hasSchema = schema != null && !schema.isBlank();
        String sql = "SELECT attr_name, attr_type_name, length, precision, scale, attr_no "
                + (hasSchema
                        ? "FROM all_type_attrs WHERE owner = ? AND type_name = ? "
                        : "FROM user_type_attrs WHERE type_name = ? ")
                + "ORDER BY attr_no";
        List<DbColumnMetadataDto> result = new ArrayList<>();
        try (PreparedStatement ps = jdbc.prepareStatement(sql)) {
            if (hasSchema) {
                ps.setString(1, schema);
                ps.setString(2, typeName);
            } else {
                ps.setString(1, typeName);
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String dataType = rs.getString("attr_type_name");
                    Integer precision = getIntOrNull(rs, "precision");
                    Integer scale = getIntOrNull(rs, "scale");
                    String fullType = buildOracleFullType(dataType, precision, scale);
                    result.add(DbColumnMetadataDto.builder()
                            .columnName(rs.getString("attr_name"))
                            .dataType(dataType)
                            .mappedType(TypeMapper.mapDbTypeToDataType(fullType))
                            .isNullable(true)
                            .ordinalPosition(getIntOrNull(rs, "attr_no"))
                            .characterMaxLength(getIntOrNull(rs, "length"))
                            .numericPrecision(precision)
                            .numericScale(scale)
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
            Map<String, String> comments = firstHit(schema, tableName,
                    (o, n) -> fetchCommentsOracle(jdbc, n, o), Map::isEmpty);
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
        // 함수는 코멘트 대상 아님. owner(schema) 없이는 ALL_TAB_COMMENTS에 binding이 안 되므로 그룹화.
        Map<String, List<DbTableMetadataDto>> byOwner = new HashMap<>();
        boolean callerHasSchema = schema != null && !schema.isBlank();
        for (DbTableMetadataDto t : tables) {
            if ("FUNCTION".equalsIgnoreCase(t.getObjectType())) continue;
            String owner = t.getTableSchema();
            // owner가 비면 caller schema나 USER_TAB_COMMENTS 폴백을 사용
            byOwner.computeIfAbsent(owner == null ? "" : owner, k -> new ArrayList<>()).add(t);
        }
        if (byOwner.isEmpty()) return;
        try {
            for (Map.Entry<String, List<DbTableMetadataDto>> e : byOwner.entrySet()) {
                String owner = e.getKey().isBlank() ? (callerHasSchema ? schema : null) : e.getKey();
                Map<String, String> comments = firstHit(owner, null,
                        (o, n) -> fetchTableCommentsOracle(jdbc, o), Map::isEmpty);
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
     * Oracle: ALL_TAB_COMMENTS는 TABLE/VIEW 양쪽을 모두 커버. owner 미지정 시 USER_TAB_COMMENTS 폴백.
     */
    private Map<String, String> fetchTableCommentsOracle(Connection jdbc, String owner) throws SQLException {
        boolean hasOwner = owner != null && !owner.isBlank();
        String sql = hasOwner
                ? "SELECT TABLE_NAME, COMMENTS FROM ALL_TAB_COMMENTS WHERE OWNER = ? AND COMMENTS IS NOT NULL"
                : "SELECT TABLE_NAME, COMMENTS FROM USER_TAB_COMMENTS WHERE COMMENTS IS NOT NULL";
        return readNameComments(jdbc, sql, hasOwner ? List.of(owner) : List.of(), "TABLE_NAME", "COMMENTS");
    }

    private Map<String, String> fetchCommentsOracle(Connection jdbc, String tableName, String schema) throws SQLException {
        boolean hasSchema = schema != null && !schema.isBlank();
        String sql = hasSchema
                ? "SELECT COLUMN_NAME, COMMENTS FROM ALL_COL_COMMENTS WHERE OWNER = ? AND TABLE_NAME = ?"
                : "SELECT COLUMN_NAME, COMMENTS FROM USER_COL_COMMENTS WHERE TABLE_NAME = ?";
        return readNameComments(jdbc, sql, hasSchema ? List.of(schema, tableName) : List.of(tableName),
                "COLUMN_NAME", "COMMENTS");
    }

    static String buildOracleFullType(String dataType, Integer precision, Integer scale) {
        if (dataType == null) {
            return "varchar";
        }
        String upper = dataType.trim().toUpperCase(Locale.ROOT);
        if ("NUMBER".equals(upper) && precision != null) {
            if (scale != null && scale > 0) {
                return "NUMBER(" + precision + "," + scale + ")";
            }
            return "NUMBER(" + precision + ")";
        }
        return dataType;
    }
}
