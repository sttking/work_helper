package com.daquv.quvi.service.introspection;

import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.dto.introspection.DbSchemaSummaryDto;
import com.daquv.quvi.dto.introspection.DbTableMetadataDto;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.sql.JdbcTemplateResolver;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * CUBRID introspection — {@code information_schema} 가 <b>없어서</b> {@code db_class}·
 * {@code db_attribute} 를 읽는다. 표준 카탈로그 경로에 태울 수 없는 것이 이 클래스가 있는 이유다.
 *
 * <p>여기서 schema 는 <b>소유자</b>({@code owner_name})다. CUBRID 11.2 의 user schema 부터 계정마다
 * 제 이름의 스키마를 갖고 그 전 판은 소유자가 전역 이름공간 하나를 나눠 쓰는데, 카탈로그 열은 두
 * 경우 모두 {@code owner_name} 이라 조회가 갈리지 않는다.
 *
 * <p>⚠️ {@code db_attribute} 에는 컬럼이 아닌 행이 섞여 있다 — {@code attr_type} 이 {@code 'CLASS'}
 * (클래스 속성)·{@code 'SHARED'}(공유 속성)인 행은 테이블의 열이 아니다. 안 거르면 어느 행에도
 * 실려 있지 않은 컬럼이 스키마에 생긴다.
 */
@Slf4j
@Component
public class CubridIntrospectionStrategy extends AbstractJdbcIntrospectionStrategy {

    public CubridIntrospectionStrategy(JdbcTemplateResolver jdbcTemplateResolver) {
        super(jdbcTemplateResolver);
    }

    @Override
    public Set<DbType> supportedTypes() {
        return Set.of(DbType.CUBRID);
    }

    /**
     * 기본 스키마를 지어내지 않는다 — 접속 계정이 곧 소유자이므로 {@code null}(= 소유자 미한정)이
     * "내가 볼 수 있는 것 전부"라는 뜻이 되고, 그게 이 방언에서 기대하는 목록이다. databaseName 은
     * database 이름이라 소유자 이름이 아니다(ClickHouse 와 갈리는 자리).
     */
    @Override
    public String defaultSchema(DbSource conn) {
        return null;
    }

    @Override
    protected List<DbTableMetadataDto> fetchTables(Connection jdbc, DbSource conn, String schema)
            throws SQLException {
        boolean hasSchema = schema != null && !schema.isBlank();
        String sql = "SELECT class_name AS table_name, owner_name AS table_schema, "
                + "       CASE class_type WHEN 'VCLASS' THEN 'VIEW' ELSE 'BASE TABLE' END AS table_type, "
                + "       comment "
                + "FROM db_class WHERE is_system_class = 'NO' "
                + (hasSchema ? "AND owner_name = ? " : "")
                + "ORDER BY owner_name, class_name";
        List<DbTableMetadataDto> result = new ArrayList<>();
        try (PreparedStatement ps = jdbc.prepareStatement(sql)) {
            if (hasSchema) {
                // 소유자는 무인용 식별자로 접히므로 카탈로그에 대문자로 든다 — 그대로 비교하면
                // 소문자로 입력한 스키마가 빈 목록을 낸다.
                ps.setString(1, schema.toUpperCase(Locale.ROOT));
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String rawType = rs.getString("table_type");
                    String comment = rs.getString("comment");
                    result.add(DbTableMetadataDto.builder()
                            .tableName(rs.getString("table_name"))
                            .tableSchema(rs.getString("table_schema"))
                            .tableType(rawType)
                            .objectType(DbObjectType.normalize(rawType))
                            .comment(comment == null || comment.isBlank() ? null : comment)
                            .build());
                }
            }
        }
        return result;
    }

    @Override
    protected List<DbSchemaSummaryDto> fetchSchemas(Connection jdbc, DbSource conn) throws SQLException {
        return readSchemaCounts(jdbc,
                "SELECT owner_name, COUNT(*) FROM db_class WHERE is_system_class = 'NO' GROUP BY owner_name",
                Set.of());
    }

    @Override
    protected List<DbColumnMetadataDto> fetchColumns(Connection jdbc, DbSource conn,
            String tableName, String schema) throws SQLException {
        boolean hasSchema = schema != null && !schema.isBlank();
        // prec 은 문자형에서 길이, 수치형에서 정밀도라 두 칸에 나눠 싣는다 — 한 칸에 담으면
        // VARCHAR(40) 이 precision 40 인 수치형처럼 보인다.
        String sql = "SELECT a.attr_name AS column_name, a.data_type, a.def_order, a.is_nullable, "
                + "       a.default_value, a.prec, a.scale, a.comment "
                + "FROM db_attribute a WHERE a.class_name = ? AND a.attr_type = 'INSTANCE' "
                + (hasSchema ? "AND EXISTS (SELECT 1 FROM db_class c WHERE c.class_name = a.class_name "
                        + "AND c.owner_name = ?) " : "")
                + "ORDER BY a.def_order";
        List<DbColumnMetadataDto> result = new ArrayList<>();
        try (PreparedStatement ps = jdbc.prepareStatement(sql)) {
            // 클래스 이름은 무인용이면 소문자로 접혀 카탈로그에 든다 — 소유자와 접는 방향이 반대다.
            ps.setString(1, tableName.toLowerCase(Locale.ROOT));
            if (hasSchema) {
                ps.setString(2, schema.toUpperCase(Locale.ROOT));
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String dataType = rs.getString("data_type");
                    String comment = rs.getString("comment");
                    result.add(DbColumnMetadataDto.builder()
                            .columnName(rs.getString("column_name"))
                            .dataType(dataType)
                            .mappedType(TypeMapper.mapDbTypeToDataType(dataType))
                            .isNullable("YES".equalsIgnoreCase(rs.getString("is_nullable")))
                            // def_order 는 0-based 이고 상류 계약은 1-based 다.
                            .ordinalPosition(rs.getInt("def_order") + 1)
                            .columnDefault(rs.getString("default_value"))
                            .characterMaxLength(isCharacterType(dataType) ? getIntOrNull(rs, "prec") : null)
                            .numericPrecision(isCharacterType(dataType) ? null : getIntOrNull(rs, "prec"))
                            .numericScale(getIntOrNull(rs, "scale"))
                            .comment(comment == null || comment.isBlank() ? null : comment)
                            .build());
                }
            }
        }
        return result;
    }

    private static boolean isCharacterType(String dataType) {
        if (dataType == null) {
            return false;
        }
        return switch (dataType.trim().toUpperCase(Locale.ROOT)) {
            case "CHAR", "VARCHAR", "STRING", "NCHAR", "VARNCHAR", "BIT", "VARBIT" -> true;
            default -> false;
        };
    }
}
