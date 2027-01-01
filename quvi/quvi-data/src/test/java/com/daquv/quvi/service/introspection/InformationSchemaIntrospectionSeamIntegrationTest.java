package com.daquv.quvi.service.introspection;

import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.dto.introspection.DbTableMetadataDto;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.service.sql.JdbcTemplateResolver;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * Purpose: boundary — `InformationSchemaIntrospectionStrategy` ↔ real PostgreSQL 16
 *          (compose 서비스 `postgres`) 의 information_schema / pg_proc / pg_description 쿼리 contract.
 *          단위 테스트 (`InformationSchemaIntrospectionStrategyTest`) 가 SQL 문자열 패턴만
 *          잠그는 반면 이건 *진짜 PG* 에 쿼리를 쏴서 반환 형상까지 검증한다.
 *            (1) 테이블 listing: BASE TABLE / VIEW / FUNCTION 분리 + system schema 제외
 *            (2) object_type 정규화: `BASE TABLE` → `TABLE`, `VIEW`, `FUNCTION`
 *            (3) 테이블 comment: PG `COMMENT ON TABLE/VIEW` 가 `pg_description objsubid=0`
 *                으로 채워짐. FUNCTION 에는 comment 채움 시도 없음 (skip 최적화 확인)
 *            (4) RETURNS TABLE 함수의 OUT 인자 (`proargmodes='t'`) 가 컬럼으로 추출됨
 *            (5) 컬럼 매핑: `character varying` → `varchar` / `integer` → `integer` /
 *                `timestamp` → `datetime` (TypeMapper 와 정합), nullable + default + length
 *                채워짐
 *            (6) 컬럼 comment: `COMMENT ON COLUMN` 이 채워지고 미지정은 null
 *
 *          JdbcTemplateResolver 만 mock (운영 `setSchemaIfNeeded` 우회) — 그 외 모든 layer
 *          는 real. PG SQL/카탈로그 동작이 minor version 사이 미묘하게 바뀌면 잡힘.
 *          실행: `docker-compose.dialect-it.yml` (postgres 서비스 + Failsafe `-Dgroups=dialect`).
 *          호스트는 `DIALECT_POSTGRES_HOST` (기본 compose 서비스명).
 */
@Tag("dialect")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@ExtendWith(MockitoExtension.class)
class InformationSchemaIntrospectionSeamIntegrationTest {

    private static final String DATABASE = "testdb";
    private static final String USER = "testuser";
    private static final String PASSWORD = "testpw";

    @Mock
    private JdbcTemplateResolver jdbcTemplateResolver;

    private HikariDataSource dataSource;
    private JdbcTemplate jdbc;
    private InformationSchemaIntrospectionStrategy strategy;
    private DbSource conn;

    @BeforeAll
    void setUp() {
        HikariConfig cfg = new HikariConfig();
        String host = System.getenv().getOrDefault("DIALECT_POSTGRES_HOST",
                System.getProperty("dialect.postgres.host", "postgres"));
        cfg.setJdbcUrl("jdbc:postgresql://" + host + ":5432/" + DATABASE);
        cfg.setUsername(USER);
        cfg.setPassword(PASSWORD);
        dataSource = new HikariDataSource(cfg);
        jdbc = new JdbcTemplate(dataSource);

        // 픽스처 DDL + 코멘트
        jdbc.execute("CREATE TABLE users ("
                + "id SERIAL PRIMARY KEY, "
                + "email VARCHAR(255) NOT NULL, "
                + "name VARCHAR(100), "
                + "age INTEGER DEFAULT 0, "
                + "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        jdbc.execute("COMMENT ON COLUMN users.email IS '사용자 이메일'");
        jdbc.execute("COMMENT ON COLUMN users.name IS '이름'");
        jdbc.execute("COMMENT ON TABLE users IS '사용자 테이블'");
        jdbc.execute("CREATE TABLE orders (id BIGSERIAL PRIMARY KEY, user_id INTEGER NOT NULL)");
        jdbc.execute("CREATE VIEW active_users_v AS SELECT id, email FROM users WHERE name IS NOT NULL");
        jdbc.execute("COMMENT ON VIEW active_users_v IS '활성 사용자 뷰'");
        // 테이블 반환 함수 (TABLE 모드 OUT 인자) — branchQ 식
        jdbc.execute("CREATE OR REPLACE FUNCTION recent_users(days_back INTEGER) "
                + "RETURNS TABLE(uid INTEGER, uemail VARCHAR) AS $$ "
                + "BEGIN "
                + "  RETURN QUERY SELECT u.id, u.email FROM users u WHERE u.created_at > now() - (days_back || ' days')::interval; "
                + "END; $$ LANGUAGE plpgsql");
        jdbc.execute("CREATE SCHEMA sales");
        jdbc.execute("CREATE TABLE sales.ledger (id INTEGER)");
        jdbc.execute("CREATE SCHEMA empty_one");

        strategy = new InformationSchemaIntrospectionStrategy(jdbcTemplateResolver);
        conn = DbSource.builder().id(1L).dbType(DbType.POSTGRESQL).databaseName("testdb").build();

        when(jdbcTemplateResolver.introspect(any(DbSource.class), any()))
                .thenAnswer(inv -> jdbc.execute(inv.<ConnectionCallback<Object>>getArgument(1)));
    }

    @AfterAll
    void tearDown() {
        if (dataSource != null) dataSource.close();
    }

    @Test
    void listTables_with_public_schema_finds_fixture_tables() {
        List<DbTableMetadataDto> tables = strategy.listTables(conn, "public");

        assertThat(tables)
                .extracting("tableName", "tableSchema", "tableType")
                .contains(tuple("users", "public", "BASE TABLE"), tuple("orders", "public", "BASE TABLE"));
    }

    @Test
    void listSchemas_counts_tables_and_views_per_schema_and_skips_system_and_empty_schemas() {
        assertThat(strategy.listSchemas(conn)).hasValueSatisfying(schemas -> assertThat(schemas)
                .extracting("schemaName", "tableCount")
                .containsExactlyInAnyOrder(tuple("public", 3), tuple("sales", 1)));
    }

    @Test
    void listTables_without_schema_returns_all_base_tables() {
        List<DbTableMetadataDto> tables = strategy.listTables(conn, null);
        assertThat(tables).extracting("tableName").contains("users", "orders");
        // 시스템 스키마는 제외돼야 함
        assertThat(tables).extracting("tableSchema")
                .doesNotContain("pg_catalog", "information_schema");
    }

    @Test
    void listTables_normalizes_objectType_for_table_view_function() {
        List<DbTableMetadataDto> tables = strategy.listTables(conn, "public");
        assertThat(tables)
                .extracting("tableName", "objectType")
                .contains(
                        tuple("users", "TABLE"),
                        tuple("orders", "TABLE"),
                        tuple("active_users_v", "VIEW"),
                        tuple("recent_users", "FUNCTION"));
    }

    @Test
    void listTables_populates_table_comment_from_pg_description() {
        List<DbTableMetadataDto> tables = strategy.listTables(conn, "public");

        DbTableMetadataDto users = tables.stream()
                .filter(t -> "users".equals(t.getTableName())).findFirst().orElseThrow();
        assertThat(users.getComment()).isEqualTo("사용자 테이블");

        DbTableMetadataDto activeUsersV = tables.stream()
                .filter(t -> "active_users_v".equals(t.getTableName())).findFirst().orElseThrow();
        assertThat(activeUsersV.getComment()).isEqualTo("활성 사용자 뷰");

        // 코멘트가 없는 테이블은 null
        DbTableMetadataDto orders = tables.stream()
                .filter(t -> "orders".equals(t.getTableName())).findFirst().orElseThrow();
        assertThat(orders.getComment()).isNull();

        // FUNCTION에는 코멘트 채움 시도가 없어야 함 (없으니 null)
        DbTableMetadataDto recentUsers = tables.stream()
                .filter(t -> "recent_users".equals(t.getTableName())).findFirst().orElseThrow();
        assertThat(recentUsers.getComment()).isNull();
    }

    @Test
    void listColumns_extracts_function_table_result_columns() {
        // 함수의 RETURNS TABLE 컬럼이 OUT 인자(proargmodes='t')로 잡혀 컬럼화돼야 함
        var cols = strategy.listColumns(conn, "recent_users", "public");
        assertThat(cols).extracting("columnName").contains("uid", "uemail");
    }

    @Test
    void listColumns_maps_information_schema_rows() {
        List<DbColumnMetadataDto> cols = strategy.listColumns(conn, "users", "public");

        assertThat(cols).extracting("columnName")
                .containsExactly("id", "email", "name", "age", "created_at");

        DbColumnMetadataDto email = cols.stream().filter(c -> c.getColumnName().equals("email")).findFirst().orElseThrow();
        assertThat(email.getDataType()).isEqualTo("character varying");
        assertThat(email.getMappedType()).isEqualTo("varchar");
        assertThat(email.getIsNullable()).isFalse();
        assertThat(email.getCharacterMaxLength()).isEqualTo(255);

        DbColumnMetadataDto name = cols.stream().filter(c -> c.getColumnName().equals("name")).findFirst().orElseThrow();
        assertThat(name.getIsNullable()).isTrue();

        DbColumnMetadataDto age = cols.stream().filter(c -> c.getColumnName().equals("age")).findFirst().orElseThrow();
        assertThat(age.getColumnDefault()).contains("0");
        assertThat(age.getMappedType()).isEqualTo("integer");

        DbColumnMetadataDto createdAt = cols.stream().filter(c -> c.getColumnName().equals("created_at")).findFirst().orElseThrow();
        assertThat(createdAt.getMappedType()).isEqualTo("datetime");
    }

    @Test
    void listColumns_populates_comments_from_pg_description() {
        List<DbColumnMetadataDto> cols = strategy.listColumns(conn, "users", "public");

        DbColumnMetadataDto email = cols.stream().filter(c -> c.getColumnName().equals("email")).findFirst().orElseThrow();
        assertThat(email.getComment()).isEqualTo("사용자 이메일");

        DbColumnMetadataDto name = cols.stream().filter(c -> c.getColumnName().equals("name")).findFirst().orElseThrow();
        assertThat(name.getComment()).isEqualTo("이름");

        DbColumnMetadataDto id = cols.stream().filter(c -> c.getColumnName().equals("id")).findFirst().orElseThrow();
        assertThat(id.getComment()).isNull();
    }
}
