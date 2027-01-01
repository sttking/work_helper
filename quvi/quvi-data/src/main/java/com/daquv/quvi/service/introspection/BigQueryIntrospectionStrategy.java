package com.daquv.quvi.service.introspection;

import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.dto.introspection.DbSchemaSummaryDto;
import com.daquv.quvi.dto.introspection.DbTableMetadataDto;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.sql.BigQueryService;
import com.google.cloud.bigquery.Field;
import com.google.cloud.bigquery.Table;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * BigQuery — JDBC 미사용. BigQueryService(Google SDK 래퍼) 위임.
 * dataset이 schema 포지션.
 */
@Component
@RequiredArgsConstructor
public class BigQueryIntrospectionStrategy implements IntrospectionStrategy {

    private final BigQueryService bigQueryService;

    @Override
    public Set<DbType> supportedTypes() {
        return Set.of(DbType.BIGQUERY);
    }

    // Database 칸은 project 다 — dataset 자리에 넣으면 project 이름의 dataset 을 찾는다. Schema 칸이 비면 기본 dataset 이
    // 없고(null), 목록은 project 의 dataset 전체를 돈다.
    @Override
    public String defaultSchema(DbSource conn) {
        return null;
    }

    @Override
    public List<DbTableMetadataDto> listTables(DbSource conn, String schema) {
        validateIdentifier(schema);
        List<String> datasets = (schema != null && !schema.isBlank())
                ? List.of(schema)
                : bigQueryService.listDatasets(conn);

        List<DbTableMetadataDto> result = new ArrayList<>();
        for (String dataset : datasets) {
            for (Table table : bigQueryService.listTables(conn, dataset)) {
                String rawType = table.getDefinition().getType().name();
                result.add(DbTableMetadataDto.builder()
                        .tableName(table.getTableId().getTable())
                        .tableSchema(dataset)
                        .tableType(rawType)
                        .objectType(DbObjectType.normalize(rawType))
                        .comment(table.getDescription())
                        .build());
            }
        }
        return result;
    }

    @Override
    public Optional<List<DbSchemaSummaryDto>> listSchemas(DbSource conn) {
        // 수는 싣지 않는다 — dataset 마다 API 를 한 번씩 더 불러야 해서 dataset 이 많으면 목록이 느려진다.
        return Optional.of(bigQueryService.listDatasets(conn).stream()
                .map(ds -> new DbSchemaSummaryDto(ds, null))
                .toList());
    }

    @Override
    public List<DbColumnMetadataDto> listColumns(DbSource conn, String tableName, String schema) {
        validateIdentifier(schema);
        validateIdentifier(tableName);
        if (schema == null || schema.isBlank()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "BigQuery 컬럼 조회 시 dataset(schema) 파라미터가 필요합니다.");
        }
        List<Field> fields = bigQueryService.getTableSchema(conn, schema, tableName);
        List<DbColumnMetadataDto> result = new ArrayList<>();
        for (int i = 0; i < fields.size(); i++) {
            Field field = fields.get(i);
            String dataType = field.getType().name();
            result.add(DbColumnMetadataDto.builder()
                    .columnName(field.getName())
                    .dataType(dataType)
                    .mappedType(TypeMapper.mapDbTypeToDataType(dataType))
                    .isNullable(field.getMode() != Field.Mode.REQUIRED)
                    .ordinalPosition(i + 1)
                    .comment(field.getDescription())
                    .build());
        }
        return result;
    }

    // SDK 경로는 식별자를 SQL 에 싣지 않지만, BigQuery 의 introspection SQL 템플릿은 dataset 을 백틱 안에
    // 그대로 잇는다 — 그 경로가 되살아나도 quote 를 깨지 못하게 백틱은 거절한다.
    private void validateIdentifier(String identifier) {
        IdentifierGuard.check(identifier);
        if (identifier != null && identifier.indexOf('`') >= 0) {
            throw IdentifierGuard.invalid(identifier);
        }
    }
}
