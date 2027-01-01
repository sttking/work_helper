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
 * Purpose: property — PROXY transport 의 행 상한이 <b>모든 방언에서 실재</b>하고 <b>제 자리에</b>
 * 놓이는지. PROXY gateway 는 결과를 통째로 materialize 해 돌려주므로 상한이 SQL 에서 빠지면 큰 테이블
 * 한 번이 quvi 힙을 넘긴다 — 상한을 거는 다른 지점이 없다. 방언 하나만 빠져도 그 고객사에서만
 * 런타임에 터지므로 열거로 잠근다.
 *
 * <p>자리까지 보는 이유: MSSQL {@code TOP (n)} 은 SELECT 목록 앞이고 나머지는 문장 끝이다. 뒤에
 * 덧붙이는 구현으로 회귀하면 MSSQL 에서 문법 오류가 나거나, 서브쿼리로 감싸는 구현으로 회귀하면
 * 정렬이 한 겹 내려가 "상위 N" 이 아닌 임의의 N 이 잘린다.
 *
 * <p>JDBC/BigQuery 가 빈 조각이어야 하는 것도 함께 잠근다 — 거기까지 SQL 에 상한을 넣으면
 * {@code setMaxRows}/iterate 중단과 이중으로 걸린다.
 */
class DbBrowseRowCapTest {

    private static DbSource conn(ConnectionType type, DbType dbType) {
        return DbSource.builder().connectionType(type).dbType(dbType).build();
    }

    @ParameterizedTest
    @EnumSource(DbType.class)
    @DisplayName("PROXY 은 모든 방언에서 상한 조각을 만든다 — 빠진 방언 없음")
    void everyDialectGetsARowCapOnProxy(DbType dbType) {
        DbBrowseService.RowCap cap = DbBrowseService.RowCap.of(conn(ConnectionType.PROXY, dbType), 301);

        assertThat(cap.isNone())
                .as("%s 에 행 상한 조각이 없다 — gateway 가 테이블 전체를 힙으로 돌려준다", dbType)
                .isFalse();
        assertThat(cap.prefix() + cap.suffix()).contains("301");
    }

    @Test
    @DisplayName("MSSQL 은 SELECT 목록 앞(TOP), 나머지는 문장 끝")
    void capGoesWhereTheDialectPutsIt() {
        DbBrowseService.RowCap mssql = DbBrowseService.RowCap.of(conn(ConnectionType.PROXY, DbType.MSSQL), 10);
        assertThat(mssql.prefix()).isEqualTo("TOP (10) ");
        assertThat(mssql.suffix()).isEmpty();

        DbBrowseService.RowCap oracle = DbBrowseService.RowCap.of(conn(ConnectionType.PROXY, DbType.ORACLE), 10);
        assertThat(oracle.prefix()).isEmpty();
        assertThat(oracle.suffix()).isEqualTo(" FETCH FIRST 10 ROWS ONLY");

        DbBrowseService.RowCap pg = DbBrowseService.RowCap.of(conn(ConnectionType.PROXY, DbType.POSTGRESQL), 10);
        assertThat(pg.prefix()).isEmpty();
        assertThat(pg.suffix()).isEqualTo(" LIMIT 10");
    }

    @ParameterizedTest
    @EnumSource(DbType.class)
    @DisplayName("JDBC/BigQuery 는 SQL 에 상한을 넣지 않는다 — transport 가 끊는다")
    void nonProxyTransportsCarryNoCapInSql(DbType dbType) {
        DbBrowseService.RowCap cap = DbBrowseService.RowCap.of(conn(ConnectionType.JDBC, dbType), 301);

        assertThat(cap.isNone()).isTrue();
    }
}
