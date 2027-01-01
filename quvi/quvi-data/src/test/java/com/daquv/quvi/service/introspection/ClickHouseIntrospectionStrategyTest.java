package com.daquv.quvi.service.introspection;

import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.dto.introspection.DbTableMetadataDto;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.sql.JdbcTemplateResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.ConnectionCallback;

import java.sql.Connection;
import java.util.List;

import static com.daquv.quvi.service.introspection.FakeCatalogRows.row;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — {@link ClickHouseIntrospectionStrategy} 는 {@code system.*} 를 읽고, ANSI 경로로는
 *            조용히 틀리는 자리를 지킨다.
 *            (1) null 허용 여부는 타입 문자열의 맨 바깥 {@code Nullable(} 에서만 읽는다 — {@code Array(Nullable(..))} 는 NOT NULL
 *            (2) 타입 매핑은 {@code Nullable}·{@code LowCardinality} 를 벗긴 알맹이로 한다
 *            (3) schema 를 안 고르면 시스템 database 가 목록에서 빠지고, 고르면 그 database 로 한정한다
 *            (4) 기본값 없는 컬럼의 빈 문자열은 null 로 접힌다
 *
 * <p>서버 없이 드라이버 응답 모양만 잠근다.
 */
@ExtendWith(MockitoExtension.class)
class ClickHouseIntrospectionStrategyTest {

    @Mock
    private JdbcTemplateResolver jdbcTemplateResolver;

    private ClickHouseIntrospectionStrategy strategy;

    @BeforeEach
    void setUp() {
        strategy = new ClickHouseIntrospectionStrategy(jdbcTemplateResolver);
    }

    @Test
    void supportedTypes_is_CLICKHOUSE_and_default_schema_is_the_database() {
        assertThat(strategy.supportedTypes()).containsExactly(DbType.CLICKHOUSE);
        assertThat(strategy.defaultSchema(conn())).isEqualTo("analytics");
    }

    @Test
    void isNullableType_reads_only_the_outermost_Nullable() {
        assertThat(ClickHouseIntrospectionStrategy.isNullableType("Nullable(Int32)")).isTrue();
        assertThat(ClickHouseIntrospectionStrategy.isNullableType("LowCardinality(Nullable(String))")).isTrue();
        assertThat(ClickHouseIntrospectionStrategy.isNullableType("nullable(DateTime)")).isTrue();
        assertThat(ClickHouseIntrospectionStrategy.isNullableType("Int32")).isFalse();
        assertThat(ClickHouseIntrospectionStrategy.isNullableType("LowCardinality(String)")).isFalse();
        assertThat(ClickHouseIntrospectionStrategy.isNullableType("Array(Nullable(Int32))")).isFalse();
        assertThat(ClickHouseIntrospectionStrategy.isNullableType(null)).isFalse();
    }

    @Test
    void coreType_peels_Nullable_and_LowCardinality_in_any_order() {
        assertThat(ClickHouseIntrospectionStrategy.coreType("Nullable(DateTime)")).isEqualTo("DateTime");
        assertThat(ClickHouseIntrospectionStrategy.coreType("LowCardinality(Nullable(String))")).isEqualTo("String");
        assertThat(ClickHouseIntrospectionStrategy.coreType("Nullable(LowCardinality(String))")).isEqualTo("String");
        assertThat(ClickHouseIntrospectionStrategy.coreType("Decimal(18, 2)")).isEqualTo("Decimal(18, 2)");
        // 안쪽 Nullable 은 배열의 원소 표시라 벗기지 않는다.
        assertThat(ClickHouseIntrospectionStrategy.coreType("Array(Nullable(Int32))"))
                .isEqualTo("Array(Nullable(Int32))");
        assertThat(ClickHouseIntrospectionStrategy.coreType(null)).isEmpty();
    }

    @Test
    void listColumns_reads_nullability_from_the_type_and_maps_the_core_type() throws Exception {
        DbSource conn = conn();
        FakeCatalogRows fake = new FakeCatalogRows();
        Connection jdbc = fake.connection(sql -> sql.contains("FROM system.columns") && sql.contains("ORDER BY position"),
                List.of(
                        row("column_name", "created_at", "data_type", "Nullable(DateTime)", "ordinal_position", 1,
                                "column_default", ""),
                        row("column_name", "id", "data_type", "Int64", "ordinal_position", 2,
                                "column_default", "0"),
                        row("column_name", "tags", "data_type", "Array(Nullable(Int32))", "ordinal_position", 3)));
        stubJdbc(conn, jdbc);

        List<DbColumnMetadataDto> columns = strategy.listColumns(conn, "events", "analytics");

        assertThat(columns).extracting(DbColumnMetadataDto::getColumnName).containsExactly("created_at", "id", "tags");
        assertThat(columns).extracting(DbColumnMetadataDto::getIsNullable).containsExactly(true, false, false);
        assertThat(columns.get(0).getMappedType()).isEqualTo("datetime");
        assertThat(columns.get(0).getColumnDefault()).isNull();
        assertThat(columns.get(1).getColumnDefault()).isEqualTo("0");
        assertThat(columns.get(0).getOrdinalPosition()).isEqualTo(1);
        assertThat(fake.prepared.get(0).params()).containsEntry(1, "events").containsEntry(2, "analytics");
    }

    @Test
    void listColumns_without_schema_pins_the_current_database() throws Exception {
        DbSource conn = conn();
        FakeCatalogRows fake = new FakeCatalogRows();
        stubJdbc(conn, fake.connection(sql -> true, List.of()));

        strategy.listColumns(conn, "events", null);

        assertThat(fake.prepared.get(0).sql()).contains("database = currentDatabase()");
        assertThat(fake.prepared.get(0).params()).containsOnlyKeys(1);
    }

    @Test
    void listTables_without_schema_hides_system_databases_and_with_schema_pins_it() throws Exception {
        DbSource conn = conn();
        FakeCatalogRows fake = new FakeCatalogRows();
        stubJdbc(conn, fake.connection(sql -> sql.contains("FROM system.tables") && sql.contains("table_type"),
                List.of(row("table_name", "events", "table_schema", "analytics", "table_type", "BASE TABLE"),
                        row("table_name", "v_events", "table_schema", "analytics", "table_type", "VIEW"))));

        List<DbTableMetadataDto> all = strategy.listTables(conn, null);

        assertThat(fake.prepared.get(0).sql())
                .contains("database NOT IN ('system', 'information_schema', 'INFORMATION_SCHEMA')");
        assertThat(all).extracting(DbTableMetadataDto::getObjectType)
                .containsExactly(DbObjectType.TABLE, DbObjectType.VIEW);

        FakeCatalogRows pinned = new FakeCatalogRows();
        stubJdbc(conn, pinned.connection(sql -> false, List.of()));

        strategy.listTables(conn, "analytics");

        assertThat(pinned.prepared.get(0).sql()).contains("WHERE database = ?").doesNotContain("NOT IN");
        assertThat(pinned.prepared.get(0).params()).containsEntry(1, "analytics");
    }

    private static DbSource conn() {
        return DbSource.builder().id(1L).dbType(DbType.CLICKHOUSE).host("h").port(8123).databaseName("analytics").build();
    }

    private void stubJdbc(DbSource conn, Connection jdbc) {
        when(jdbcTemplateResolver.introspect(eq(conn), any())).thenAnswer(invocation -> {
            ConnectionCallback<Object> cb = invocation.getArgument(1);
            return cb.doInConnection(jdbc);
        });
    }
}
