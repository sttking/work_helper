package com.daquv.quvi.service.dbbrowse;

import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — 미리보기 SQL 의 <b>식별자 인용부호와 한정 깊이가 dialect 축에서만</b> 결정되는지.
 * 방언 하나만 어긋나도 그 고객사에서만 런타임에 깨지고(인용부호가 틀리면 식별자가 문자열 리터럴로
 * 읽힌다) 다른 배포는 멀쩡하므로 열거로 잠근다. transport(PROXY/JDBC)는 인용부호를 바꾸지 못한다는
 * 것이 잠금의 핵심이다 — 그 축으로 물으면 PROXY 으로 붙은 BigQuery 가 큰따옴표를 받는다.
 *
 * Rule: PX-A9
 */
class DbBrowseIdentifierQuoteTest {

    private static DbSource conn(ConnectionType type, DbType dbType) {
        return DbSource.builder().connectionType(type).dbType(dbType).build();
    }

    private static DbSource conn(ConnectionType type, DbType dbType, String databaseName) {
        return DbSource.builder().connectionType(type).dbType(dbType).databaseName(databaseName).build();
    }

    @ParameterizedTest
    @EnumSource(value = DbType.class, names = {"MYSQL", "MARIA", "BIGQUERY", "DATABRICKS"})
    @DisplayName("백틱 방언은 transport 와 무관하게 백틱을 받는다")
    void backtickDialectsKeepBackticksOnEveryTransport(DbType dbType) {
        for (ConnectionType transport : ConnectionType.values()) {
            assertThat(DbBrowseService.quoteIdentifier(conn(transport, dbType), "Col"))
                    .as("%s/%s 가 백틱이 아니다 — 식별자가 문자열 리터럴로 읽힌다", dbType, transport)
                    .isEqualTo("`Col`");
        }
    }

    @ParameterizedTest
    @EnumSource(value = DbType.class,
            names = {"POSTGRESQL", "MSSQL", "ORACLE", "DB2", "REDSHIFT", "SNOWFLAKE", "DUCKDB"})
    @DisplayName("ANSI 방언은 transport 와 무관하게 큰따옴표를 받는다")
    void ansiDialectsKeepDoubleQuotesOnEveryTransport(DbType dbType) {
        for (ConnectionType transport : ConnectionType.values()) {
            assertThat(DbBrowseService.quoteIdentifier(conn(transport, dbType), "Col"))
                    .as("%s/%s 가 큰따옴표가 아니다", dbType, transport)
                    .isEqualTo("\"Col\"");
        }
    }

    @Test
    @DisplayName("BigQuery 는 transport 와 무관하게 경로 전체를 백틱 하나로 감싼다")
    void bigQueryPathIsOneBacktickPairOnEveryTransport() {
        String expected = "`my-proj.ds.tbl`";

        assertThat(DbBrowseService.qualify(
                conn(ConnectionType.JDBC, DbType.BIGQUERY, "my-proj"), "ds", "tbl"))
                .isEqualTo(expected);
        assertThat(DbBrowseService.qualify(
                conn(ConnectionType.PROXY, DbType.BIGQUERY, "my-proj"), "ds", "tbl"))
                .as("PROXY gateway 로 붙은 BigQuery 가 큰따옴표 2-part 를 받는다")
                .isEqualTo(expected);
    }

    @ParameterizedTest
    @EnumSource(value = DbType.class, names = {"SNOWFLAKE", "DATABRICKS", "DUCKDB"})
    @DisplayName("PROXY + 3-part 방언은 catalog 를 실은 3-part 를 만든다")
    void customThreePartDialectsCarryCatalog(DbType dbType) {
        String sql = DbBrowseService.qualify(conn(ConnectionType.PROXY, dbType, "cat"), "sch", "tbl");

        assertThat(sql)
                .as("%s: gateway session 이 current catalog 를 안 걸면 2-part 는 조용히 실패한다", dbType)
                .contains("cat")
                .isEqualTo(String.join(".",
                        DbBrowseService.quoteIdentifier(conn(ConnectionType.PROXY, dbType), "cat"),
                        DbBrowseService.quoteIdentifier(conn(ConnectionType.PROXY, dbType), "sch"),
                        DbBrowseService.quoteIdentifier(conn(ConnectionType.PROXY, dbType), "tbl")));
    }

    @ParameterizedTest
    @EnumSource(value = DbType.class, names = {"POSTGRESQL", "ORACLE", "MYSQL", "MSSQL", "DB2", "MARIA"})
    @DisplayName("2-part 방언은 databaseName 이 있어도 catalog 를 붙이지 않는다")
    void twoPartDialectsNeverCarryCatalog(DbType dbType) {
        String sql = DbBrowseService.qualify(conn(ConnectionType.PROXY, dbType, "somedb"), "sch", "tbl");

        assertThat(sql)
                .as("%s 에 catalog 를 붙이면 실행이 깨진다", dbType)
                .doesNotContain("somedb");
    }

    @Test
    @DisplayName("schema 가 없으면 catalog 도 붙지 않는다 — 가운데를 비운 3-part 를 만들지 않는다")
    void catalogIsOmittedWithoutSchema() {
        assertThat(DbBrowseService.qualify(
                conn(ConnectionType.PROXY, DbType.SNOWFLAKE, "cat"), null, "tbl"))
                .isEqualTo("\"tbl\"");
    }
}
