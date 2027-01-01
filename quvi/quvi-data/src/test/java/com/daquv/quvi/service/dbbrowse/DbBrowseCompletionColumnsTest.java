package com.daquv.quvi.service.dbbrowse;

import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.universe.UniverseSourceViewService;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.dto.dbbrowse.CompletionColumnsDto;
import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 편집기 자동완성이 내주는 컬럼 이름은 그 사용자가 결과로 받을 수 있는 컬럼뿐이다.
 * Access Rule 이 걷어낸 컬럼은 이름조차 후보에 오르지 않고, 통째로 막힌 테이블은 컬럼 후보가 없다.
 *
 * <p>카탈로그(information_schema)는 권한과 무관하게 모든 컬럼을 준다 — 그것을 그대로 후보로 쓰면
 * 미리보기에서는 가려진 컬럼이 입력 한 번으로 드러난다.
 *
 * Rule: AS-A15
 */
class DbBrowseCompletionColumnsTest {

    private static final DbSource CONNECTION = DbSource.builder()
            .id(7L)
            .dbType(DbType.POSTGRESQL)
            .databaseName("db")
            .build();

    private static final List<DbColumnMetadataDto> CATALOG = List.of(
            column("customer_id"), column("name"), column("resident_no"));

    private static DbColumnMetadataDto column(String name) {
        return DbColumnMetadataDto.builder().columnName(name).dataType("varchar").build();
    }

    private static PhysicalSqlGateway.Shaped shaped(boolean accessApplied) {
        return new PhysicalSqlGateway.Shaped(ExecutableSqlFixtures.of("SELECT * FROM customers"),
                null, accessApplied, List.of(), Set.of());
    }

    private static PhysicalSqlGateway.Shaped rejected() {
        return new PhysicalSqlGateway.Shaped(null, "이 테이블은 조회할 수 없습니다.", true, List.of(), Set.of());
    }

    /** 셰이핑이 걸린 결과는 헤더에서 {@code resident_no} 를 뺀 채 돌아온다. */
    private static DbBrowseService service(PhysicalSqlGateway.Shaped answer) {
        DbSourceService connections = mock(DbSourceService.class);
        when(connections.dbSourceForTurn(anyString(), any())).thenReturn(Optional.of(CONNECTION));

        InformationSchemaService catalog = mock(InformationSchemaService.class);
        when(catalog.getDefaultSchema(7L)).thenReturn("public");
        when(catalog.getColumns(eq(7L), eq("customers"), eq("public"))).thenReturn(CATALOG);
        when(catalog.getColumns(eq(7L), eq("missing"), eq("public"))).thenReturn(List.of());
        when(catalog.getColumns(eq(7L), eq("AI_매출"), eq("public"))).thenReturn(CATALOG);

        PhysicalSqlGateway physical = mock(PhysicalSqlGateway.class);
        when(physical.shaped(anyString(), any(), anyString(), any(), anyString(), any())).thenReturn(answer);

        SqlExecutor executor = mock(SqlExecutor.class);
        when(executor.streamBounded(any(), any(), any(), anyString(), anyString(), any(), any()))
                .thenAnswer(inv -> {
                    SqlExecutor.RowBatchHandler handler = inv.getArgument(5);
                    handler.onHeader(List.of(
                            new ColumnHeader("customer_id", ColumnType.VARCHAR),
                            new ColumnHeader("name", ColumnType.VARCHAR)));
                    return false;
                });

        return new DbBrowseService(connections, mock(UniverseSourceViewService.class),
                mock(SettingService.class), catalog, executor,
                mock(SemanticSqlGateway.class), physical, mock(TableRemarkService.class),
                mock(AccessShapingService.class), mock(ReverseCodeMappingApplier.class));
    }

    private static List<String> namesOf(CompletionColumnsDto dto) {
        return dto.tables().stream()
                .flatMap(t -> t.columns().stream())
                .map(CompletionColumnsDto.Column::name)
                .toList();
    }

    @Test
    @DisplayName("Access Rule 이 걷어낸 컬럼은 이름조차 후보에 없다")
    void shapedColumnsAreNotSuggested() {
        CompletionColumnsDto dto = service(shaped(true))
                .completionColumns("user", null, null, List.of("customers"));

        assertThat(namesOf(dto)).containsExactly("customer_id", "name");
    }

    @Test
    @DisplayName("규칙이 걸리지 않은 테이블은 카탈로그의 컬럼이 그대로 후보다")
    void unshapedTableSuggestsCatalogColumns() {
        CompletionColumnsDto dto = service(shaped(false))
                .completionColumns("user", null, null, List.of("customers"));

        assertThat(namesOf(dto)).containsExactly("customer_id", "name", "resident_no");
    }

    @Test
    @DisplayName("통째로 막힌 테이블·없는 테이블·반쯤 쓴 이름은 거부 대신 빠진다")
    void unusableTablesAreSkipped() {
        assertThat(service(rejected())
                .completionColumns("user", null, null, List.of("customers")).tables()).isEmpty();
        assertThat(service(shaped(false))
                .completionColumns("user", null, null, List.of("missing", "cust omers", "customers"))
                .tables())
                .extracting(CompletionColumnsDto.TableColumns::table)
                .containsExactly("customers");
    }

    @Test
    @DisplayName("한글 테이블도 영문 테이블처럼 컬럼 후보를 낸다")
    void koreanTableSuggestsColumns() {
        CompletionColumnsDto dto = service(shaped(false))
                .completionColumns("user", null, null, List.of("AI_매출"));

        assertThat(dto.tables()).extracting(CompletionColumnsDto.TableColumns::table).containsExactly("AI_매출");
    }
}
