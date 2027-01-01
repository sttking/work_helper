package com.daquv.quvi.service.introspection;

import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.dto.introspection.DbSchemaSummaryDto;
import com.daquv.quvi.dto.introspection.DbTableMetadataDto;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.sql.JdbcTemplateResolver;
import com.daquv.quvi.util.Strings;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 카탈로그 테이블이 아니라 <b>JDBC {@link DatabaseMetaData}</b> 를 읽는 직결 introspection 의 공통 베이스.
 *
 * <p>카탈로그 SQL 을 쓰지 않는 이유: 서버 계열마다 시스템 테이블이 다르고, 붙어 본 적 없는 서버의 사전 뷰를
 * 추측으로 쓰면 틀려도 첫 실접속까지 드러나지 않는다. {@code DatabaseMetaData} 는 드라이버가 그 차이를
 * 흡수한다 — 드라이버가 서버에 설치된 메타데이터 프로시저에 기댈 수 있다는 전제가 대신 생긴다.
 *
 * <p>여기서 schema 는 <b>소유자</b>(owner)다. catalog 는 넘기지 않는다 — URL 이 이미 DB 하나로 붙어
 * 있어서 {@code null} 이 "지금 DB" 를 뜻한다.
 *
 * <p>⚠️ {@code DatabaseMetaData} 의 이름 인자는 LIKE 패턴이다 — {@code _} 가 한 글자 와일드카드라
 * {@code A_B} 가 {@code AXB} 까지 끌고 온다. 이스케이프하고, 받은 행을 이름으로 한 번 더 거른다.
 */
public abstract class MetaDataIntrospectionStrategy extends AbstractJdbcIntrospectionStrategy {

    /** 사용자 객체만. 시스템 테이블은 드라이버가 {@code SYSTEM TABLE} 로 따로 보고한다. */
    private static final String[] TABLE_TYPES = {"TABLE", "VIEW"};

    protected MetaDataIntrospectionStrategy(JdbcTemplateResolver jdbcTemplateResolver) {
        super(jdbcTemplateResolver);
    }

    /**
     * 스키마를 지정하지 않았을 때 목록에서 뺄 시스템 스키마 — <b>소문자</b>로 준다. 드라이버가 시스템 뷰를
     * {@code VIEW} 로 보고하는 서버는 여기서 걸러야 사용자 테이블 사이에 섞이지 않는다.
     */
    protected Set<String> systemSchemasLower() {
        return Set.of();
    }

    @Override
    protected List<DbTableMetadataDto> fetchTables(Connection jdbc, DbSource conn, String schema)
            throws SQLException {
        DatabaseMetaData meta = jdbc.getMetaData();
        String owner = pattern(meta, schema);
        boolean hasSchema = schema != null && !schema.isBlank();
        List<DbTableMetadataDto> result = new ArrayList<>();
        try (ResultSet rs = meta.getTables(null, owner, "%", TABLE_TYPES)) {
            while (rs.next()) {
                String tableSchema = rs.getString("TABLE_SCHEM");
                if (!sameName(schema, tableSchema) || (!hasSchema && isSystemSchema(tableSchema))) {
                    continue;
                }
                String rawType = rs.getString("TABLE_TYPE");
                result.add(DbTableMetadataDto.builder()
                        .tableName(rs.getString("TABLE_NAME"))
                        .tableSchema(tableSchema)
                        .tableType(rawType)
                        .objectType(DbObjectType.normalize(rawType))
                        .comment(Strings.blankToNull(rs.getString("REMARKS")))
                        .build());
            }
        }
        return result;
    }

    @Override
    protected List<DbSchemaSummaryDto> fetchSchemas(Connection jdbc, DbSource conn) throws SQLException {
        Map<String, Integer> counts = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        try (ResultSet rs = jdbc.getMetaData().getTables(null, null, "%", TABLE_TYPES)) {
            while (rs.next()) {
                String owner = rs.getString("TABLE_SCHEM");
                if (owner != null && !owner.isBlank() && !isSystemSchema(owner)) counts.merge(owner, 1, Integer::sum);
            }
        }
        List<DbSchemaSummaryDto> result = new ArrayList<>();
        counts.forEach((owner, n) -> result.add(new DbSchemaSummaryDto(owner, n)));
        return result;
    }

    @Override
    protected List<DbColumnMetadataDto> fetchColumns(Connection jdbc, DbSource conn,
            String tableName, String schema) throws SQLException {
        DatabaseMetaData meta = jdbc.getMetaData();
        // schema 를 안 주면 소유자마다 같은 이름의 테이블이 따로 올 수 있어 소유자별로 모은다.
        Map<String, List<DbColumnMetadataDto>> byOwner = new LinkedHashMap<>();
        try (ResultSet rs = meta.getColumns(null, pattern(meta, schema), pattern(meta, tableName), "%")) {
            while (rs.next()) {
                if (!sameName(tableName, rs.getString("TABLE_NAME"))
                        || !sameName(schema, rs.getString("TABLE_SCHEM"))) {
                    continue;
                }
                String dataType = rs.getString("TYPE_NAME");
                boolean character = isCharacterType(rs.getInt("DATA_TYPE"));
                // COLUMN_SIZE 는 문자형에서 길이, 수치형에서 정밀도라 두 칸에 나눠 싣는다 — 한 칸에 담으면
                // VARCHAR(40) 이 precision 40 인 수치형처럼 보인다.
                Integer size = getIntOrNull(rs, "COLUMN_SIZE");
                byOwner.computeIfAbsent(String.valueOf(rs.getString("TABLE_SCHEM")), k -> new ArrayList<>())
                        .add(DbColumnMetadataDto.builder()
                        .columnName(rs.getString("COLUMN_NAME"))
                        .dataType(dataType)
                        .mappedType(TypeMapper.mapDbTypeToDataType(dataType))
                        .isNullable("YES".equalsIgnoreCase(rs.getString("IS_NULLABLE")))
                        .ordinalPosition(rs.getInt("ORDINAL_POSITION"))
                        .columnDefault(rs.getString("COLUMN_DEF"))
                        .characterMaxLength(character ? size : null)
                        .numericPrecision(character ? null : size)
                        .numericScale(getIntOrNull(rs, "DECIMAL_DIGITS"))
                        .comment(Strings.blankToNull(rs.getString("REMARKS")))
                        .build());
            }
        }
        return singleOwner(byOwner, tableName, schema);
    }

    /**
     * schema 를 줬으면 행을 합치고, 안 줬으면 시스템 스키마를 뺀 뒤 소유자가 하나여야 한다 — 같은 이름의 테이블을
     * 소유자 수만큼 이어 붙이면 컬럼이 겹치고 {@code ordinalPosition} 이 엇갈린다.
     */
    private List<DbColumnMetadataDto> singleOwner(Map<String, List<DbColumnMetadataDto>> byOwner,
            String tableName, String schema) {
        boolean hasSchema = schema != null && !schema.isBlank();
        if (hasSchema || byOwner.size() <= 1) {
            return byOwner.values().stream().flatMap(List::stream).toList();
        }
        Map<String, List<DbColumnMetadataDto>> userOwners = new LinkedHashMap<>(byOwner);
        userOwners.keySet().removeIf(this::isSystemSchema);
        if (userOwners.size() == 1) {
            return userOwners.values().iterator().next();
        }
        throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                "테이블 " + tableName + " 이(가) 여러 스키마에 있어 하나로 정할 수 없습니다. 스키마를 지정하세요: "
                        + String.join(", ", (userOwners.isEmpty() ? byOwner : userOwners).keySet()));
    }

    private boolean isSystemSchema(String schema) {
        return schema != null && systemSchemasLower().contains(schema.toLowerCase(Locale.ROOT));
    }

    /** 이름을 LIKE 패턴 자리에 싣는다. {@code null} 은 "거르지 않음" 이라 그대로 둔다. */
    private static String pattern(DatabaseMetaData meta, String name) throws SQLException {
        if (name == null || name.isBlank()) {
            return null;
        }
        String escape = meta.getSearchStringEscape();
        if (escape == null || escape.isEmpty()) {
            return name;
        }
        return name.replace(escape, escape + escape)
                .replace("_", escape + "_")
                .replace("%", escape + "%");
    }

    /**
     * 패턴이 걸러 준 행을 이름으로 다시 대조한다. 대소문자는 접어서 본다 — 서버 정렬 순서가 대소문자를
     * 가리지 않는 배포에서는 드라이버가 입력과 다른 글자로 돌려준다.
     */
    private static boolean sameName(String expected, String actual) {
        return expected == null || expected.isBlank() || expected.equalsIgnoreCase(actual);
    }

    private static boolean isCharacterType(int jdbcType) {
        return switch (jdbcType) {
            case Types.CHAR, Types.VARCHAR, Types.LONGVARCHAR,
                 Types.NCHAR, Types.NVARCHAR, Types.LONGNVARCHAR -> true;
            default -> false;
        };
    }
}
