package com.daquv.quvi.service.introspection;

import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.dto.introspection.DbTableMetadataDto;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.service.sql.ProxyService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — `/schema` REST introspection contract + identifier URL-encode
 *          + dispatch 우선순위 비대칭.
 *
 *          PROXY introspection 은 SQL 을 만들지 않고 gateway 의 전용 REST 경로를 호출한다
 *          (v3.0 SQL Proxy 형태 회귀). 잠그는 invariant:
 *            (1) supportedTypes = empty — dispatch 비대칭: byType 레지스트리 미등록, connectionType==PROXY
 *                조건으로 직접 dispatch
 *            (2) defaultSchema = null — 프록시는 schema 를 gateway 에 위임
 *            (3) listTables → GET {base}/schema/tables[?schema=] (schema 있으면 쿼리, 없으면 생략)
 *            (4) listColumns → GET {base}/schema/table/{tableName}[?schema=]
 *            (5) 응답 행 → DTO 매핑: table_type → objectType(normalize), *_remarks → comment,
 *                data_type → mappedType + is_nullable("YES"/"NO"). fetchSchema 가 키를 소문자
 *                정규화하므로 필드명은 소문자로 읽는다 (case-insensitive 는 fetchSchema 책임)
 *            (6) schema·tableName 은 문자 종류를 묻지 않고 URL-encode 해서 싣는다 — 한글·공백이 든
 *                실제 이름이 gateway 에 그대로 닿는다(공백은 path 에서 '+' 가 아니라 %20).
 *                빈 값·제어문자만 fetchSchema 호출 전에 거부
 *
 *          NOTE: 응답 envelope(캐리어 vs v3.0 레거시) 흡수·키 소문자화는 {@code ProxyService.fetchSchema}
 *          책임이며 그쪽 테스트가 잠근다. 여기서는 fetchSchema 를 mock 해 경로·매핑만 검증한다.
 *
 * Rule: PX-C1, PX-C13, PX-I4, PX-I6
 */
@ExtendWith(MockitoExtension.class)
class ProxyIntrospectionStrategyTest {

    @Mock
    private ProxyService proxyService;

    private ProxyIntrospectionStrategy strategy;

    @BeforeEach
    void setUp() {
        strategy = new ProxyIntrospectionStrategy(proxyService);
    }

    /** fetchSchema 가 돌려주는 row-map (키는 소문자 정규화된 상태). */
    private static Map<String, Object> row(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }

    @Test
    void supportedTypes_is_empty() {
        assertThat(strategy.supportedTypes()).isEmpty();
    }

    @Test
    void defaultSchema_is_null() {
        DbSource c = ConnectionFixtures.createProxyConnection();
        assertThat(strategy.defaultSchema(c)).isNull();
    }

    // ── listTables ──

    @Test
    void listTables_requests_schema_tables_path_with_schema_and_maps() {
        DbSource conn = ConnectionFixtures.createProxyConnection();

        when(proxyService.fetchSchema(eq(conn), eq("/schema/tables?schema=my_schema")))
                .thenReturn(List.of(
                        row("table_name", "orders", "table_schema", "my_schema",
                                "table_type", "BASE TABLE", "table_remarks", "Order records"),
                        row("table_name", "recent_users", "table_schema", "my_schema",
                                "table_type", "FUNCTION")));

        List<DbTableMetadataDto> tables = strategy.listTables(conn, "my_schema");

        assertThat(tables).hasSize(2);
        assertThat(tables.get(0).getTableSchema()).isEqualTo("my_schema");
        // table_type → objectType(normalize), table_remarks → comment
        assertThat(tables).extracting("tableName", "objectType", "comment")
                .containsExactly(
                        tuple("orders", "TABLE", "Order records"),
                        tuple("recent_users", "FUNCTION", null));
    }

    @Test
    void listTables_without_schema_omits_query_string() {
        DbSource conn = ConnectionFixtures.createProxyConnection();
        when(proxyService.fetchSchema(eq(conn), eq("/schema/tables")))
                .thenReturn(List.of(row("table_name", "orders", "table_type", "VIEW")));

        List<DbTableMetadataDto> tables = strategy.listTables(conn, null);

        assertThat(tables).hasSize(1);
        assertThat(tables.get(0).getObjectType()).isEqualTo("VIEW");
    }

    // ── listColumns ──

    @Test
    void listColumns_requests_table_path_and_maps_columns() {
        DbSource conn = ConnectionFixtures.createProxyConnection();

        when(proxyService.fetchSchema(eq(conn), eq("/schema/table/orders?schema=my_schema")))
                .thenReturn(List.of(
                        row("column_name", "id", "data_type", "integer", "is_nullable", "NO",
                                "ordinal_position", 1, "column_remarks", "Primary key"),
                        row("column_name", "name", "data_type", "varchar", "is_nullable", "YES",
                                "ordinal_position", 2, "character_maximum_length", 255)));

        List<DbColumnMetadataDto> columns = strategy.listColumns(conn, "orders", "my_schema");

        assertThat(columns).hasSize(2);
        DbColumnMetadataDto idCol = columns.get(0);
        assertThat(idCol.getColumnName()).isEqualTo("id");
        assertThat(idCol.getDataType()).isEqualTo("integer");
        assertThat(idCol.getMappedType()).isEqualTo("integer");
        assertThat(idCol.getIsNullable()).isFalse();
        assertThat(idCol.getOrdinalPosition()).isEqualTo(1);
        assertThat(idCol.getComment()).isEqualTo("Primary key");

        DbColumnMetadataDto nameCol = columns.get(1);
        assertThat(nameCol.getIsNullable()).isTrue();
        assertThat(nameCol.getCharacterMaxLength()).isEqualTo(255);
    }

    // ── Identifier — 문자 종류는 막지 않고 URL-encode, 빈 값·제어문자만 fetchSchema 호출 전에 거부 ──

    @Test
    void listColumns_url_encodes_korean_table_and_schema() {
        DbSource conn = ConnectionFixtures.createProxyConnection();
        when(proxyService.fetchSchema(eq(conn),
                eq("/schema/table/AI_%EB%A7%A4%EC%B6%9C?schema=%EC%98%81%EC%97%85")))
                .thenReturn(List.of(row("column_name", "id", "data_type", "integer")));

        List<DbColumnMetadataDto> columns = strategy.listColumns(conn, "AI_매출", "영업");

        assertThat(columns).extracting(DbColumnMetadataDto::getColumnName).containsExactly("id");
    }

    @Test
    void listColumns_encodes_space_as_percent20_not_plus() {
        DbSource conn = ConnectionFixtures.createProxyConnection();
        when(proxyService.fetchSchema(eq(conn), eq("/schema/table/order%20items%2Bv2")))
                .thenReturn(List.of(row("column_name", "id")));

        assertThat(strategy.listColumns(conn, "order items+v2", null)).hasSize(1);
    }

    @Test
    void listTables_rejects_control_character_in_schema() {
        DbSource conn = ConnectionFixtures.createProxyConnection();
        assertThatThrownBy(() -> strategy.listTables(conn, "bad\nschema"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Invalid identifier");
    }

    @Test
    void listColumns_rejects_empty_schema() {
        DbSource conn = ConnectionFixtures.createProxyConnection();
        assertThatThrownBy(() -> strategy.listColumns(conn, "orders", ""))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Invalid identifier");
    }

    @Test
    void listColumns_requires_table_name() {
        DbSource conn = ConnectionFixtures.createProxyConnection();
        assertThatThrownBy(() -> strategy.listColumns(conn, "  ", "public"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("required");
    }
}
