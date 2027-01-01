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
 * Purpose: invariant — {@link CubridIntrospectionStrategy} 는 {@code db_class}·{@code db_attribute} 를 읽고,
 *            조용히 틀리는 자리를 지킨다.
 *            (1) 컬럼은 {@code attr_type = 'INSTANCE'} 행만, 표는 시스템 클래스를 뺀 행만 읽는다
 *            (2) 소유자는 대문자로, 클래스(표) 이름은 소문자로 접어 바인드한다
 *            (3) {@code def_order} 는 0-based 라 1 을 더해 1-based 로 싣는다
 *            (4) {@code prec} 은 문자형이면 길이 칸, 수치형이면 정밀도 칸에만 싣는다
 *            (5) 기본 스키마를 지어내지 않는다 — null
 *
 * <p>서버 없이 드라이버 응답 모양만 잠근다.
 */
@ExtendWith(MockitoExtension.class)
class CubridIntrospectionStrategyTest {

    @Mock
    private JdbcTemplateResolver jdbcTemplateResolver;

    private CubridIntrospectionStrategy strategy;

    @BeforeEach
    void setUp() {
        strategy = new CubridIntrospectionStrategy(jdbcTemplateResolver);
    }

    @Test
    void supportedTypes_is_CUBRID_and_default_schema_is_not_invented() {
        assertThat(strategy.supportedTypes()).containsExactly(DbType.CUBRID);
        assertThat(strategy.defaultSchema(conn())).isNull();
    }

    @Test
    void listColumns_reads_instance_attributes_only_and_folds_owner_up_and_class_down() throws Exception {
        DbSource conn = conn();
        FakeCatalogRows fake = new FakeCatalogRows();
        stubJdbc(conn, fake.connection(sql -> true, List.of()));

        strategy.listColumns(conn, "Orders", "dba");

        assertThat(fake.prepared.get(0).sql()).contains("a.attr_type = 'INSTANCE'").contains("c.owner_name = ?");
        assertThat(fake.prepared.get(0).params()).containsEntry(1, "orders").containsEntry(2, "DBA");
    }

    @Test
    void listColumns_without_schema_does_not_bind_an_owner() throws Exception {
        DbSource conn = conn();
        FakeCatalogRows fake = new FakeCatalogRows();
        stubJdbc(conn, fake.connection(sql -> true, List.of()));

        strategy.listColumns(conn, "Orders", null);

        assertThat(fake.prepared.get(0).sql()).doesNotContain("owner_name");
        assertThat(fake.prepared.get(0).params()).containsOnlyKeys(1);
    }

    @Test
    void listColumns_makes_position_one_based_and_splits_prec_by_type_family() throws Exception {
        DbSource conn = conn();
        FakeCatalogRows fake = new FakeCatalogRows();
        stubJdbc(conn, fake.connection(sql -> true, List.of(
                row("column_name", "name", "data_type", "VARCHAR", "def_order", 0, "is_nullable", "NO",
                        "prec", 40, "scale", 0, "comment", "  "),
                row("column_name", "amount", "data_type", "NUMERIC", "def_order", 1, "is_nullable", "YES",
                        "prec", 15, "scale", 2, "comment", "합계"),
                row("column_name", "memo", "data_type", "STRING", "def_order", 2, "is_nullable", "YES",
                        "scale", 0))));

        List<DbColumnMetadataDto> columns = strategy.listColumns(conn, "orders", "DBA");

        assertThat(columns).extracting(DbColumnMetadataDto::getOrdinalPosition).containsExactly(1, 2, 3);
        assertThat(columns).extracting(DbColumnMetadataDto::getIsNullable).containsExactly(false, true, true);

        DbColumnMetadataDto name = columns.get(0);
        assertThat(name.getCharacterMaxLength()).isEqualTo(40);
        assertThat(name.getNumericPrecision()).isNull();
        assertThat(name.getComment()).isNull();

        DbColumnMetadataDto amount = columns.get(1);
        assertThat(amount.getCharacterMaxLength()).isNull();
        assertThat(amount.getNumericPrecision()).isEqualTo(15);
        assertThat(amount.getNumericScale()).isEqualTo(2);
        assertThat(amount.getComment()).isEqualTo("합계");

        // prec 이 비면 길이도 비어 있다 — 0 으로 읽히지 않는다.
        assertThat(columns.get(2).getCharacterMaxLength()).isNull();
    }

    @Test
    void listTables_excludes_system_classes_and_folds_the_owner_up() throws Exception {
        DbSource conn = conn();
        FakeCatalogRows fake = new FakeCatalogRows();
        stubJdbc(conn, fake.connection(sql -> true, List.of(
                row("table_name", "orders", "table_schema", "DBA", "table_type", "BASE TABLE"),
                row("table_name", "v_orders", "table_schema", "DBA", "table_type", "VIEW", "comment", "뷰"))));

        List<DbTableMetadataDto> tables = strategy.listTables(conn, "dba");

        assertThat(fake.prepared.get(0).sql()).contains("is_system_class = 'NO'").contains("owner_name = ?");
        assertThat(fake.prepared.get(0).params()).containsEntry(1, "DBA");
        assertThat(tables).extracting(DbTableMetadataDto::getComment).containsExactly(null, "뷰");
        assertThat(tables.get(1).getObjectType()).isEqualTo(DbObjectType.VIEW);
    }

    private static DbSource conn() {
        return DbSource.builder().id(1L).dbType(DbType.CUBRID).host("h").port(33000).databaseName("demodb").build();
    }

    private void stubJdbc(DbSource conn, Connection jdbc) {
        when(jdbcTemplateResolver.introspect(eq(conn), any())).thenAnswer(invocation -> {
            ConnectionCallback<Object> cb = invocation.getArgument(1);
            return cb.doInConnection(jdbc);
        });
    }
}
