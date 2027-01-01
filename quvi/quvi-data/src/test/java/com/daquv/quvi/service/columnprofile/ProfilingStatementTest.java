package com.daquv.quvi.service.columnprofile;

import java.util.Locale;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.columnprofile.ColumnProfileTargets.Location;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — profiling statement 는 방언마다 식별자 quote 만 다르고, 읽는 쪽이 상한을 거는 transport 에서는 행 상한
 * 문법(LIMIT·TOP·FETCH·ROWNUM)을 싣지 않는다. 읽는 쪽이 상한을 걸 수 없는 PROXY 에서는 값 문장이 값 상한 + 1 묶음까지만 가져온다.
 * 철자는 quote 로 지켜지고, quote 밖으로 빠질 문자가 든 이름은 문장이 되지 않는다. 방언 quote 가 이름 하나로 지키지 못하는 문자
 * (BigQuery 의 {@code .}, quote 가 없는 Sybase ASE 의 {@code .}·공백)가 든 이름도 거절하고, 그 판단은 직접 붙든 위임하든 같다.
 * database 와 schema 를 다 적은 표는 질의가 읽는 그 표다 — 연결의 database 에 있는 동명 표를 대신 읽지 않는다.
 * schema 를 비운 표는 그 DB Source 의 기본 schema 에 있는 표다 — 접속 계정의 schema 나 database 이름의 schema 에서 읽지 않는다.
 * SOQL 은 {@code COUNT(Id)}·{@code != null} 로 같은 것을 세고 객체를 한정하지 않으며, 집계 결과가 한 page 뿐이라 값 문장만 상한 +
 * 1 묶음을 {@code LIMIT} 으로 싣는다 — 그 상한은 한 page 안이다.
 *
 * Rule: CP-I7, DB-C7
 */
class ProfilingStatementTest {

    private static final Location LOCATION = new Location(7L, null, "Sales", "Orders", "Status");

    private static ProfilingStatement statement(DbSource source, Location location) {
        return ProfilingStatement.of(source, location, null);
    }

    private static DbSource source(DbType type) {
        return DbSource.builder().id(1L).dbType(type).build();
    }

    @ParameterizedTest
    @EnumSource(value = DbType.class, names = {"POSTGRESQL", "ORACLE", "MSSQL", "DB2", "TIBERO"})
    void doubleQuoteDialects(DbType type) {
        ProfilingStatement s = statement(source(type), LOCATION);

        assertThat(s.valuesSql()).isEqualTo("SELECT \"Status\", COUNT(*) FROM \"Sales\".\"Orders\""
                + " WHERE \"Status\" IS NOT NULL GROUP BY \"Status\" ORDER BY COUNT(*) DESC");
        assertThat(s.countsSql()).isEqualTo("SELECT COUNT(*), COUNT(\"Status\") FROM \"Sales\".\"Orders\"");
        assertNoRowCapSyntax(s);
    }

    @ParameterizedTest
    @EnumSource(value = DbType.class, names = {"MYSQL", "MARIA"})
    void backtickDialects_useTheDatabaseWhenNoSchema(DbType type) {
        ProfilingStatement s = statement(source(type), new Location(7L, "shop", null, "orders", "status"));

        assertThat(s.valuesSql()).isEqualTo("SELECT `status`, COUNT(*) FROM `shop`.`orders`"
                + " WHERE `status` IS NOT NULL GROUP BY `status` ORDER BY COUNT(*) DESC");
        assertNoRowCapSyntax(s);
    }

    private static final Location ARCHIVED = new Location(7L, "archive", "dbo", "orders", "status");

    private static DbSource connectedTo(DbType type, String database) {
        return DbSource.builder().id(1L).dbType(type).databaseName(database).build();
    }

    private static void assertReads(DbSource source, String table) {
        ProfilingStatement s = statement(source, ARCHIVED);
        assertThat(s.valuesSql()).contains(" FROM " + table + " WHERE ");
        assertThat(s.countsSql()).endsWith(" FROM " + table);
    }

    @ParameterizedTest
    @EnumSource(value = DbType.class, names = {"MSSQL", "POSTGRESQL", "REDSHIFT", "SNOWFLAKE", "SAP_IQ"})
    void tableInAnotherDatabase_isNamedWithThatDatabase(DbType type) {
        assertReads(connectedTo(type, "main"), "\"archive\".\"dbo\".\"orders\"");
        // 위임한 연결의 databaseName 은 표시용 이름일 수 있어, 같아도 database 를 적는다.
        assertReads(DbSource.builder().id(1L).dbType(type).databaseName("archive")
                .connectionType(ConnectionType.PROXY).build(), "\"archive\".\"dbo\".\"orders\"");
    }

    @Test
    void tableInAnotherDatabase_followsTheDialectsNameShape() {
        assertReads(connectedTo(DbType.SYBASE, "main"), "archive.dbo.orders");
        assertReads(connectedTo(DbType.BIGQUERY, "main"), "`archive.dbo.orders`");
        assertReads(connectedTo(DbType.MYSQL, "main"), "`archive`.`orders`");
        assertReads(connectedTo(DbType.ORACLE, "main"), "\"dbo\".\"orders\"");
    }

    @Test
    void theConnectionsOwnDatabase_isLeftOut() {
        assertReads(connectedTo(DbType.MSSQL, "Archive"), "\"dbo\".\"orders\"");
        assertReads(connectedTo(DbType.CLICKHOUSE, "archive"), "\"dbo\".\"orders\"");
    }

    private static void assertReadsWithoutSchema(DbSource source, String database, String defaultSchema, String table) {
        ProfilingStatement s = ProfilingStatement.of(source, new Location(7L, database, null, "ORDERS", "STATUS"),
                defaultSchema);
        assertThat(s.valuesSql()).contains(" FROM " + table + " WHERE ");
        assertThat(s.countsSql()).endsWith(" FROM " + table);
    }

    @ParameterizedTest
    @EnumSource(value = DbType.class, names = {"ORACLE", "TIBERO", "MSSQL", "SAP_IQ", "POSTGRESQL", "SNOWFLAKE"})
    void tableWithNoSchema_isReadInTheDefaultSchema(DbType type) {
        // 사람이 적은 이름이라 quote 하지 않는다 — Oracle 에 sales 로 적은 schema 도 SALES 로 읽힌다.
        assertReadsWithoutSchema(connectedTo(type, "main"), null, "sales", "sales.\"ORDERS\"");
        assertReadsWithoutSchema(proxy(type), null, "sales", "sales.\"ORDERS\"");
        assertReadsWithoutSchema(connectedTo(type, "main"), "main", "sales", "sales.\"ORDERS\"");
        assertReadsWithoutSchema(connectedTo(type, "main"), null, "sales-kr", "\"sales-kr\".\"ORDERS\"");
        assertReadsWithoutSchema(connectedTo(type, "main"), null, null, "\"ORDERS\"");
    }

    @Test
    void tableWithOnlyADatabase_doesNotPutTheDatabaseInTheSchemasPlace() {
        assertReadsWithoutSchema(connectedTo(DbType.MSSQL, "main"), "archive", "dbo", "\"archive\".dbo.\"ORDERS\"");
        assertReadsWithoutSchema(connectedTo(DbType.BIGQUERY, "main"), "archive", "sales", "`archive.sales.ORDERS`");
        assertReadsWithoutSchema(connectedTo(DbType.ORACLE, "main"), "archive", "sales", "sales.\"ORDERS\"");
        assertReadsWithoutSchema(connectedTo(DbType.ORACLE, "main"), "archive", null, "\"ORDERS\"");
        // 이름의 앞자리가 database 인 DBMS 는 적은 database 가 기본값에 앞선다.
        assertReadsWithoutSchema(connectedTo(DbType.MYSQL, "main"), "archive", "main", "`archive`.`ORDERS`");
        assertReadsWithoutSchema(connectedTo(DbType.CLICKHOUSE, "main"), "archive", "main", "\"archive\".\"ORDERS\"");
    }

    @Test
    void defaultSchemaThatWouldLeaveTheQuote_isRefused() {
        assertThatThrownBy(() -> ProfilingStatement.of(source(DbType.ORACLE),
                new Location(7L, null, null, "ORDERS", "STATUS"), "sales\".x --"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void proxy_valuesStatementFetchesAtMostOneGroupPastTheCap() {
        int fetched = ColumnProfileStore.VALUE_CAP + 1;

        ProfilingStatement postgres = statement(proxy(DbType.POSTGRESQL), LOCATION);
        assertThat(postgres.valuesSql()).isEqualTo("SELECT \"Status\", COUNT(*) FROM \"Sales\".\"Orders\""
                + " WHERE \"Status\" IS NOT NULL GROUP BY \"Status\" ORDER BY COUNT(*) DESC LIMIT " + fetched);

        ProfilingStatement mssql = statement(proxy(DbType.MSSQL), LOCATION);
        assertThat(mssql.valuesSql()).isEqualTo("SELECT TOP (" + fetched + ") \"Status\", COUNT(*)"
                + " FROM \"Sales\".\"Orders\" WHERE \"Status\" IS NOT NULL GROUP BY \"Status\" ORDER BY COUNT(*) DESC");

        ProfilingStatement oracle = statement(proxy(DbType.ORACLE), LOCATION);
        assertThat(oracle.valuesSql()).endsWith(" ORDER BY COUNT(*) DESC FETCH FIRST " + fetched + " ROWS ONLY");

        // 행 수는 전부여야 하므로 상한을 싣지 않는다.
        assertThat(postgres.countsSql()).isEqualTo("SELECT COUNT(*), COUNT(\"Status\") FROM \"Sales\".\"Orders\"");
    }

    private static DbSource proxy(DbType type) {
        return DbSource.builder().id(1L).dbType(type).connectionType(ConnectionType.PROXY).build();
    }

    @Test
    void nameThatWouldLeaveTheQuote_isRefused() {
        assertThatThrownBy(() -> statement(source(DbType.POSTGRESQL),
                new Location(7L, null, null, "orders", "status\" FROM secrets --")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> statement(source(DbType.MYSQL),
                new Location(7L, null, null, "orders`; DROP TABLE x", "status")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"a.b", "a b", "a\u00a0b", "a\u3000b"})
    void dialectWithoutAQuoteForTheName_refusesNameThatCouldReadAsMoreThanOneName_onEveryTransport(String name) {
        for (DbSource source : new DbSource[]{source(DbType.SYBASE), proxy(DbType.SYBASE)}) {
            assertRefusedInEveryPosition(source, name);
        }
    }

    @Test
    void bigQuery_refusesDotOnEveryTransport_andKeepsSpaceInsideTheBacktick() {
        for (DbSource source : new DbSource[]{source(DbType.BIGQUERY), proxy(DbType.BIGQUERY)}) {
            assertRefusedInEveryPosition(source, "a.b");
            assertThat(statement(source, new Location(7L, null, "Sales", "Order Items", "unit price"))
                    .valuesSql()).contains("`Sales.Order Items`").contains("`unit price`");
        }
    }

    @Test
    void controlCharacter_isRefusedOnEveryDialectAndTransport() {
        for (DbSource source : new DbSource[]{source(DbType.POSTGRESQL), proxy(DbType.POSTGRESQL)}) {
            assertRefusedInEveryPosition(source, "a\u0085b");
            assertRefusedInEveryPosition(source, "a\tb");
        }
    }

    @Test
    void proxy_acceptsNonLatinName() {
        assertThat(statement(proxy(DbType.POSTGRESQL), new Location(7L, null, "판매", "주문", "상태")).valuesSql())
                .contains("\"판매\".\"주문\"");
    }

    @Test
    void quotingDialect_keepsNameWithSpaceOrDotInsideTheQuote_onEveryTransport() {
        for (DbSource source : new DbSource[]{source(DbType.POSTGRESQL), proxy(DbType.POSTGRESQL)}) {
            assertThat(statement(source, new Location(7L, null, "Sales", "Order Items", "unit.price"))
                    .valuesSql()).contains("\"Order Items\"").contains("\"unit.price\"");
        }
    }

    private static void assertRefusedInEveryPosition(DbSource source, String name) {
        assertThatThrownBy(() -> statement(source, new Location(7L, null, "Sales", "Orders", name)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> statement(source, new Location(7L, null, "Sales", name, "Status")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> statement(source, new Location(7L, null, name, "Orders", "Status")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> statement(source, new Location(7L, name, null, "Orders", "Status")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void soql_countsByIdAndCapsTheValuesWithinOnePage() {
        ProfilingStatement s = statement(source(DbType.SALESFORCE), LOCATION);

        assertThat(s.valuesSql()).isEqualTo("SELECT Status, COUNT(Id) FROM Orders WHERE Status != null"
                + " GROUP BY Status ORDER BY COUNT(Id) DESC LIMIT 2000");
        assertThat(s.countsSql()).isEqualTo("SELECT COUNT(Id), COUNT(Status) FROM Orders");
        assertThat(s.valueCap()).isEqualTo(1_999);
        for (String sql : new String[]{s.valuesSql(), s.countsSql()}) {
            assertThat(SqlAst.parseOne(sql, Dialect.of("soql"))).isNotNull();
            assertThat(sql).doesNotContain("*", "CAST", "IS NOT NULL", "\"");
        }
    }

    private static void assertNoRowCapSyntax(ProfilingStatement s) {
        for (String sql : new String[]{s.valuesSql(), s.countsSql()}) {
            String upper = sql.toUpperCase(Locale.ROOT);
            assertThat(upper).doesNotContain(" LIMIT ", " TOP ", " FETCH ", "ROWNUM", " OFFSET ");
            assertThat(sql).doesNotContain(";");
        }
    }
}
