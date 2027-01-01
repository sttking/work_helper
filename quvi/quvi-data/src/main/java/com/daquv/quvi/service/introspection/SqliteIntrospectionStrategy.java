package com.daquv.quvi.service.introspection;

import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.dto.introspection.DbSchemaSummaryDto;
import com.daquv.quvi.dto.introspection.DbTableMetadataDto;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.sql.JdbcTemplateResolver;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * SQLite introspection — {@code information_schema} 가 없어 {@code sqlite_master} 와
 * {@code pragma_table_info} 를 읽는다. 코멘트를 담을 자리가 없는 DBMS 라 코멘트 훅은 비워 둔다.
 *
 * <p>스키마는 DB 파일 이름공간이다 — 연결한 파일이 {@code main} 이고, 다른 이름은 {@code ATTACH} 한 파일이다.
 */
@Component
public class SqliteIntrospectionStrategy extends AbstractJdbcIntrospectionStrategy {

    private static final String MAIN = "main";

    public SqliteIntrospectionStrategy(JdbcTemplateResolver jdbcTemplateResolver) {
        super(jdbcTemplateResolver);
    }

    @Override
    public Set<DbType> supportedTypes() {
        return Set.of(DbType.SQLITE);
    }

    @Override
    public String defaultSchema(DbSource conn) {
        return MAIN;
    }

    @Override
    protected List<DbTableMetadataDto> fetchTables(Connection jdbc, DbSource conn, String schema)
            throws SQLException {
        String target = schemaOrMain(schema);
        // 스키마 자리는 바인드가 안 된다. IdentifierGuard 는 문자 종류를 묻지 않으므로 따옴표 안의 따옴표를 겹쳐 쓴다.
        // sqlite_ 로 시작하는 이름은 엔진의 내부 표(sqlite_sequence·sqlite_stat1 등)다.
        String sql = "SELECT name, type FROM \"" + target.replace("\"", "\"\"") + "\".sqlite_master "
                + "WHERE type IN ('table', 'view') AND name NOT LIKE 'sqlite\\_%' ESCAPE '\\' "
                + "ORDER BY name";
        List<DbTableMetadataDto> result = new ArrayList<>();
        try (PreparedStatement ps = jdbc.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                String rawType = "view".equals(rs.getString("type")) ? "VIEW" : "BASE TABLE";
                result.add(DbTableMetadataDto.builder()
                        .tableName(rs.getString("name"))
                        .tableSchema(target)
                        .tableType(rawType)
                        .objectType(DbObjectType.normalize(rawType))
                        .build());
            }
        }
        return result;
    }

    @Override
    protected List<DbSchemaSummaryDto> fetchSchemas(Connection jdbc, DbSource conn) throws SQLException {
        // schema 는 붙어 있는 DB 파일이다(main + ATTACH). temp 는 연결마다 새로 생기는 임시 공간이라 뺀다.
        List<String> names = new ArrayList<>();
        try (PreparedStatement ps = jdbc.prepareStatement("PRAGMA database_list");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                String name = rs.getString("name");
                if (name != null && !"temp".equalsIgnoreCase(name)) names.add(name);
            }
        }
        List<DbSchemaSummaryDto> result = new ArrayList<>();
        for (String name : names) {
            // PRAGMA 가 돌려준 이름이라 식별자 검증 없이 싣되, 따옴표 안의 따옴표만 겹쳐 쓴다.
            String sql = "SELECT COUNT(*) FROM \"" + name.replace("\"", "\"\"") + "\".sqlite_master "
                    + "WHERE type IN ('table', 'view') AND name NOT LIKE 'sqlite\\_%' ESCAPE '\\'";
            try (PreparedStatement ps = jdbc.prepareStatement(sql);
                 ResultSet rs = ps.executeQuery()) {
                result.add(new DbSchemaSummaryDto(name, rs.next() ? rs.getInt(1) : 0));
            }
        }
        return result;
    }

    @Override
    protected List<DbColumnMetadataDto> fetchColumns(Connection jdbc, DbSource conn,
            String tableName, String schema) throws SQLException {
        String sql = "SELECT cid, name, type, \"notnull\", dflt_value FROM pragma_table_info(?, ?) ORDER BY cid";
        List<DbColumnMetadataDto> result = new ArrayList<>();
        try (PreparedStatement ps = jdbc.prepareStatement(sql)) {
            ps.setString(1, tableName);
            ps.setString(2, schemaOrMain(schema));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    // 선언 타입은 비어 있을 수 있다(SQLite 는 타입 없는 컬럼을 받는다) — TypeMapper 가 varchar 로 접는다.
                    String dataType = rs.getString("type");
                    result.add(DbColumnMetadataDto.builder()
                            .columnName(rs.getString("name"))
                            .dataType(dataType)
                            .mappedType(TypeMapper.mapDbTypeToDataType(dataType))
                            .isNullable(rs.getInt("notnull") == 0)
                            // cid 는 0-based 이고 상류 계약은 1-based 다.
                            .ordinalPosition(rs.getInt("cid") + 1)
                            .columnDefault(rs.getString("dflt_value"))
                            .build());
                }
            }
        }
        return result;
    }

    private static String schemaOrMain(String schema) {
        return schema == null || schema.isBlank() ? MAIN : schema;
    }
}
