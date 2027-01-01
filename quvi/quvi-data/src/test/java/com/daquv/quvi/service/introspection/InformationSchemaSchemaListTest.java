package com.daquv.quvi.service.introspection;

import com.daquv.quvi.dto.introspection.DbSchemaSummaryDto;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.sql.JdbcTemplateResolver;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: boundary — information_schema 를 쓰는 방언의 schema 목록 SQL 을 실제 카탈로그(H2)에 쏜다.
 * 잠그는 주장: schema 목록은 테이블·뷰가 하나라도 보이는 schema 만 내고, 그 수는 테이블과 뷰를 합친 것이며,
 * 시스템 schema 는 카탈로그가 대문자로 내도 빠진다.
 */
class InformationSchemaSchemaListTest {

    private static SingleConnectionDataSource dataSource;
    private static InformationSchemaIntrospectionStrategy strategy;
    private static DbSource conn;

    @BeforeAll
    static void setUp() {
        dataSource = new SingleConnectionDataSource(
                "jdbc:h2:mem:schema-list;DB_CLOSE_DELAY=-1;MODE=PostgreSQL", "sa", "", true);
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("CREATE SCHEMA SALES");
        jdbc.execute("CREATE TABLE SALES.ORDERS (ID INT)");
        jdbc.execute("CREATE TABLE SALES.CUSTOMERS (ID INT)");
        jdbc.execute("CREATE VIEW SALES.V_ORDERS AS SELECT ID FROM SALES.ORDERS");
        jdbc.execute("CREATE SCHEMA HR");
        jdbc.execute("CREATE TABLE HR.EMPLOYEES (ID INT)");
        jdbc.execute("CREATE SCHEMA EMPTY_ONE");

        JdbcTemplateResolver resolver = mock(JdbcTemplateResolver.class);
        when(resolver.introspect(any(DbSource.class), any()))
                .thenAnswer(inv -> jdbc.execute(inv.<ConnectionCallback<Object>>getArgument(1)));
        strategy = new InformationSchemaIntrospectionStrategy(resolver);
        conn = DbSource.builder().id(1L).dbType(DbType.POSTGRESQL).databaseName("schema-list").build();
    }

    @AfterAll
    static void tearDown() {
        dataSource.destroy();
    }

    @Test
    void listsSchemasThatShowTablesOrViewsWithTheirCount() {
        assertThat(strategy.listSchemas(conn)).hasValueSatisfying(schemas -> assertThat(schemas)
                .extracting(DbSchemaSummaryDto::getSchemaName, DbSchemaSummaryDto::getTableCount)
                .containsExactlyInAnyOrder(tuple("SALES", 3), tuple("HR", 1)));
    }
}
