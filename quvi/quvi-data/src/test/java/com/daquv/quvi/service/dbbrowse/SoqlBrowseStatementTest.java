package com.daquv.quvi.service.dbbrowse;

import com.daquv.quvi.dto.dbbrowse.TablePreviewRequest;
import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: boundary — 데이터 미리보기가 Salesforce 로 보내는 문장은 SOQL 이 읽는 문장이다: {@code *}·감싸기·CAST 없이 field 를
 * 이름으로 늘어놓고(여러 행 질의가 거절하는 base64 field 는 빼고), 필터 값은 field 타입대로 적으며(숫자·불리언·날짜는 따옴표
 * 없이, 순간값은 초까지 쓴 UTC, 글은 역슬래시 이스케이프), NULL 은 {@code = null} 이다. 그 타입으로 적을 수 없는 값은 받지 않는다.
 */
@DisplayName("데이터 미리보기 — SOQL 문장")
class SoqlBrowseStatementTest {

    private static final DbSource SALESFORCE = DbSource.builder().id(1L).dbType(DbType.SALESFORCE)
            .connectionType(ConnectionType.JDBC).host("example.my.salesforce.com").build();

    private static DbColumnMetadataDto column(String name, String type, String mapped) {
        return DbColumnMetadataDto.builder().columnName(name).dataType(type).mappedType(mapped).build();
    }

    private static final List<DbColumnMetadataDto> COLUMNS = List.of(
            column("Id", "id", "varchar"), column("Name", "string", "varchar"),
            column("Amount", "currency", "number"), column("IsWon", "boolean", "boolean"),
            column("CloseDate", "date", "date"), column("LastModifiedDate", "datetime", "datetime"),
            column("Attachment__c", "base64", "varchar"));

    private static TablePreviewRequest.ColumnFilter filter(String column, List<String> values, boolean includeNull) {
        return new TablePreviewRequest.ColumnFilter(column, values, includeNull);
    }

    @Test
    @DisplayName("필터·정렬이 없으면 field 목록 하나다 — base64 field 는 빠진다")
    void plainPreviewListsFields() {
        String soql = DbBrowseService.flatSelect(SALESFORCE, "Opportunity", COLUMNS, null, null);

        assertThat(soql).isEqualTo("SELECT Id, Name, Amount, IsWon, CloseDate, LastModifiedDate FROM Opportunity");
        assertThat(SqlAst.parseOne(soql, Dialect.of("soql"))).isNotNull();
    }

    @Test
    @DisplayName("필터 값은 field 타입대로 적고 NULL 은 = null, 정렬은 그 SELECT 의 ORDER BY 다")
    void filtersAreWrittenByFieldType() {
        String soql = DbBrowseService.flatSelect(SALESFORCE, "Opportunity", COLUMNS, List.of(
                        filter("Name", List.of("O'Brien"), true),
                        filter("Amount", List.of("1250.50"), false),
                        filter("IsWon", List.of("TRUE"), false),
                        filter("CloseDate", List.of("2026-11-30"), false),
                        filter("LastModifiedDate", List.of("2026-11-03T08:30+09:00"), false)),
                new TablePreviewRequest.SortSpec("Amount", "desc"));

        assertThat(soql).isEqualTo("SELECT Id, Name, Amount, IsWon, CloseDate, LastModifiedDate FROM Opportunity"
                + " WHERE (Name IN ('O\\'Brien') OR Name = null) AND (Amount IN (1250.50)) AND (IsWon IN (true))"
                + " AND (CloseDate IN (2026-11-30)) AND (LastModifiedDate IN (2026-11-02T23:30:00Z))"
                + " ORDER BY Amount DESC");
        assertThat(SqlAst.parseOne(soql, Dialect.of("soql"))).isNotNull();
    }

    @Test
    @DisplayName("field 타입으로 적을 수 없는 값은 받지 않는다 — 조건을 빼면 필터가 조용히 풀린다")
    void valueNotOfTheFieldTypeIsRefused() {
        assertThatThrownBy(() -> DbBrowseService.flatSelect(SALESFORCE, "Opportunity", COLUMNS,
                List.of(filter("Amount", List.of("1 OR Id != null"), false)), null))
                .isInstanceOf(BusinessException.class);
    }
}
