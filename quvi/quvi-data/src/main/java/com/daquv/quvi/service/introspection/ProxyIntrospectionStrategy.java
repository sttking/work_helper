package com.daquv.quvi.service.introspection;

import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.dto.introspection.DbTableMetadataDto;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.sql.ProxyService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * PROXY transport — JDBC 미사용. 스키마 introspection 을 gateway 의 전용 REST 경로로 위임한다.
 * SQL 을 만들지 않는다 — dialect 는 gateway 내부에 고정되어 있어 quvi-data 는 introspection SQL 을 생성할
 * 필요가 없다:
 * <ul>
 *   <li>{@code GET {base}/schema/tables[?schema={schema}]} — 테이블/뷰(및 함수) 목록</li>
 *   <li>{@code GET {base}/schema/table/{tableName}[?schema={schema}]} — 컬럼 메타</li>
 * </ul>
 * schema 는 선택값(미지정 시 gateway 가 전체 반환). 응답 행의 필드는 이름으로 해석하며,
 * {@link ProxyService#fetchSchema} 가 캐리어/레거시 응답을 흡수하고 키를 소문자로 정규화하므로
 * 외부 backend 가 키를 대/소문자 어느 쪽으로 돌려줘도 동일 매핑된다 (case-insensitive).
 *
 * <p>NOTE: dispatch 는 {@code InformationSchemaService.strategyFor} 에서 {@code connectionType==PROXY}
 * 조건으로 직접 처리하므로 {@link #supportedTypes()} 는 빈 집합을 반환한다 (byType 레지스트리 미등록).
 */
@Component
@RequiredArgsConstructor
public class ProxyIntrospectionStrategy implements IntrospectionStrategy {

    private static final String SCHEMA_BASE_PATH = "/schema";

    private final ProxyService proxyService;

    @Override
    public Set<DbType> supportedTypes() {
        return Set.of();
    }

    @Override
    public String defaultSchema(DbSource conn) {
        // 방언의 관례 기본값을 여기서 막지 않는다 — 쓸지 말지는 DbTransport 의 DEFAULT_SCHEMA 답이 정하고, 그 답이
        // 화면에 실린다. PROXY 의 답은 "불가" 라 InformationSchemaService 는 이것을 부르지 않는다.
        return null;
    }

    @Override
    public List<DbTableMetadataDto> listTables(DbSource conn, String schema) {
        IdentifierGuard.check(schema);

        String path = SCHEMA_BASE_PATH + "/tables" + schemaQuery(schema);
        List<Map<String, Object>> rows = proxyService.fetchSchema(conn, path);

        List<DbTableMetadataDto> result = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            String rawType = asString(row, "table_type");
            result.add(DbTableMetadataDto.builder()
                    .tableName(asString(row, "table_name"))
                    .tableSchema(asString(row, "table_schema"))
                    .tableType(rawType)
                    .objectType(DbObjectType.normalize(rawType))
                    .comment(asString(row, "table_remarks"))
                    .build());
        }
        return result;
    }

    @Override
    public List<DbColumnMetadataDto> listColumns(DbSource conn, String tableName, String schema) {
        requireNonBlank(tableName, "Table name");
        IdentifierGuard.check(schema);
        IdentifierGuard.check(tableName);

        String path = SCHEMA_BASE_PATH + "/table/" + urlEncode(tableName) + schemaQuery(schema);
        List<Map<String, Object>> rows = proxyService.fetchSchema(conn, path);

        List<DbColumnMetadataDto> result = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            String dataType = asString(row, "data_type");
            result.add(DbColumnMetadataDto.builder()
                    .columnName(asString(row, "column_name"))
                    .dataType(dataType)
                    .mappedType(TypeMapper.mapDbTypeToDataType(dataType))
                    .isNullable("YES".equalsIgnoreCase(asString(row, "is_nullable")))
                    .ordinalPosition(asInteger(row, "ordinal_position"))
                    .columnDefault(asString(row, "column_default"))
                    .characterMaxLength(asInteger(row, "character_maximum_length"))
                    .numericPrecision(asInteger(row, "numeric_precision"))
                    .numericScale(asInteger(row, "numeric_scale"))
                    .comment(asString(row, "column_remarks"))
                    .build());
        }
        return result;
    }

    /** schema 미지정 시 빈 문자열, 지정 시 URL-encode 된 {@code ?schema=...} 반환. */
    private String schemaQuery(String schema) {
        if (schema == null || schema.isBlank()) {
            return "";
        }
        return "?schema=" + urlEncode(schema);
    }

    private void requireNonBlank(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    name + " is required for 프록시 introspection");
        }
    }

    // URLEncoder 는 form 인코딩이라 공백을 '+' 로 낸다. path 의 '+' 는 글자 그대로 읽히므로 %20 으로 바꾼다
    // (원래 '+' 는 %2B 로 나오므로 겹치지 않는다).
    private static String urlEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    /** row-map(키 소문자 정규화됨) 에서 String 값 조회. 부재/ null 이면 null. */
    private static String asString(Map<String, Object> row, String key) {
        Object v = row.get(key);
        return v != null ? v.toString() : null;
    }

    private static Integer asInteger(Map<String, Object> row, String key) {
        Object v = row.get(key);
        if (v == null) {
            return null;
        }
        if (v instanceof Number) {
            return ((Number) v).intValue();
        }
        try {
            return Integer.parseInt(v.toString());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
