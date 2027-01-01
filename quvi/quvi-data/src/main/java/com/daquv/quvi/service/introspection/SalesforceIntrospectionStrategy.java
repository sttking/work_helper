package com.daquv.quvi.service.introspection;

import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.dto.introspection.DbTableMetadataDto;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.sql.SalesforceService;
import com.daquv.quvi.service.sql.SalesforceService.SObjectDescribe;
import com.daquv.quvi.service.sql.SalesforceService.SObjectField;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Salesforce — 객체가 테이블, field 가 컬럼이다. schema 가 없다. 객체 목록은 describeGlobal 한 번, 컬럼은 고른 객체마다 describe
 * 한 번이다 — org 의 일일 API 한도를 쓰므로 목록을 낼 때 객체마다 describe 를 돌지 않는다.
 */
@Component
@RequiredArgsConstructor
public class SalesforceIntrospectionStrategy implements IntrospectionStrategy {

    private final SalesforceService salesforceService;

    @Override
    public Set<DbType> supportedTypes() {
        return Set.of(DbType.SALESFORCE);
    }

    @Override
    public String defaultSchema(DbSource conn) {
        return null;
    }

    @Override
    public List<DbTableMetadataDto> listTables(DbSource conn, String schema) {
        List<DbTableMetadataDto> tables = new ArrayList<>();
        for (SalesforceService.SObjectSummary object : salesforceService.listObjects(conn)) {
            tables.add(DbTableMetadataDto.builder()
                    .tableName(object.name())
                    .tableType(object.custom() ? "CUSTOM OBJECT" : "STANDARD OBJECT")
                    .objectType(DbObjectType.TABLE)
                    .comment(object.label())
                    .build());
        }
        return tables;
    }

    @Override
    public List<DbColumnMetadataDto> listColumns(DbSource conn, String tableName, String schema) {
        IdentifierGuard.check(tableName);
        SObjectDescribe describe = salesforceService.describe(conn, tableName);
        List<DbColumnMetadataDto> columns = new ArrayList<>();
        for (int i = 0; i < describe.fields().size(); i++) {
            SObjectField field = describe.fields().get(i);
            ColumnType type = SalesforceService.columnTypeOf(field.type());
            columns.add(DbColumnMetadataDto.builder()
                    .columnName(field.name())
                    .dataType(field.type())
                    .mappedType(mappedType(type, field.scale()))
                    .isNullable(field.nillable())
                    .ordinalPosition(i + 1)
                    .characterMaxLength(type == ColumnType.VARCHAR && field.length() > 0 ? field.length() : null)
                    .numericPrecision(type == ColumnType.DECIMAL && field.precision() > 0 ? field.precision() : null)
                    .numericScale(type == ColumnType.DECIMAL && field.precision() > 0 ? field.scale() : null)
                    .comment(comment(field))
                    .build());
        }
        return columns;
    }

    // 조인이 없어 부모 객체의 field 는 관계 이름으로만 닿는다 — 그 이름이 describe 밖 어디에도 없어, 질의를 쓰는 쪽이 보게 여기 싣는다.
    static String comment(SObjectField field) {
        if (field.relationshipName() == null || field.referenceTo().isEmpty()) {
            return field.label();
        }
        String reference = (field.masterDetail() ? "master-detail" : "lookup") + " to "
                + String.join(", ", field.referenceTo()) + " (relationship " + field.relationshipName()
                + "); read its fields as " + field.relationshipName() + ".<field>, e.g. " + field.relationshipName()
                + ".Name";
        return field.label() == null ? reference : field.label() + " — " + reference;
    }

    private static String mappedType(ColumnType type, int scale) {
        return switch (type) {
            case BOOLEAN -> "boolean";
            case INTEGER, BIGINT -> "integer";
            case DECIMAL -> scale == 0 ? "integer" : "number";
            case DOUBLE -> "number";
            case DATE -> "date";
            case TIME -> "time";
            case TIMESTAMP, TIMESTAMP_TZ -> "datetime";
            default -> "varchar";
        };
    }
}
