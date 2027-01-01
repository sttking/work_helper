package com.daquv.quvi.util;

import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.util.DbSourceDisplay.Coordinate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — DB Source 를 <b>가리키는</b> 표시는 접속 좌표 전체를 한 줄로 보이고, 비어 있는
 * 슬롯은 인쇄하지 않으며, 같은 줄이 둘 이상 겹칠 때에만 기본 schema 를 덧붙여 가른다.
 *
 * <p>이 줄은 사람이 소스를 고르는 유일한 근거다. 슬롯 하나(이름)만 보이면 그 값이 겹치는 소스를 고를 수
 * 없고, 빈 슬롯이 그대로 인쇄되면(`://null:0/`) 라벨의 신뢰가 끝난다.
 *
 * <p>고객 화면용 이름은 반대 제약을 진다 — 접속 좌표는 절대 인쇄하지 않고, 이름이 겹쳐도 schema·순번 같은
 * 구분자를 붙이지 않는다. 겹침은 배선을 아는 쪽의 관심사다.
 *
 * Rule: DB-I9
 */
@DisplayName("소스 표시 — 접속 좌표 한 줄")
class DbSourceDisplayTest {

    @Test
    @DisplayName("주소·포트·database 가 한 줄로 보인다")
    void fullCoordinate_rendersAsOneLine() {
        assertThat(DbSourceDisplay.url(new Coordinate(
                DbType.POSTGRESQL, "10.0.0.5", 5432, "sales_db", null, "public")))
                .isEqualTo("postgresql://10.0.0.5:5432/sales_db");
    }

    @Test
    @DisplayName("빈 슬롯은 인쇄하지 않고 접는다")
    void emptySlots_areFolded() {
        assertThat(DbSourceDisplay.url(new Coordinate(
                DbType.BIGQUERY, null, null, "analytics_ds", null, null)))
                .as("주소 슬롯이 빈 소스는 authority 없이 보인다")
                .isEqualTo("bigquery://analytics_ds");
        assertThat(DbSourceDisplay.url(new Coordinate(
                DbType.POSTGRESQL, "10.0.0.5", null, null, null, null)))
                .as("포트·database 가 없으면 그 자리는 아예 없다")
                .isEqualTo("postgresql://10.0.0.5");
        assertThat(DbSourceDisplay.url(new Coordinate(
                DbType.POSTGRESQL, "  ", null, "  ", null, null)))
                .as("공백만 든 슬롯도 빈 슬롯이다")
                .isEqualTo("postgresql");
    }

    @Test
    @DisplayName("파일 기반 소스는 경로가 database 슬롯에 실려 그대로 경로로 보인다")
    void filePathCoordinate_rendersAsPath() {
        assertThat(DbSourceDisplay.url(new Coordinate(
                DbType.DUCKDB, null, null, "/data/warehouse.duckdb", null, null)))
                .isEqualTo("duckdb:///data/warehouse.duckdb");
    }

    @Test
    @DisplayName("SID 를 든 소스는 SID 가 경로다 — 실행 URL 조립과 같은 우선순위")
    void sidTakesThePathSlot() {
        assertThat(DbSourceDisplay.url(new Coordinate(
                DbType.ORACLE, "10.0.0.9", 1521, "ignored_db", "ORCL", null)))
                .isEqualTo("oracle://10.0.0.9:1521/ORCL");
    }

    @Test
    @DisplayName("SID 는 Oracle 에서만 경로다 — 다른 dialect 에 남은 SID 는 database 이름·파일 경로를 가리지 않는다")
    void sidIsReadOnlyForOracle() {
        assertThat(DbSourceDisplay.url(new Coordinate(
                DbType.TIBERO, "10.0.0.9", 8629, "tibero_db", "STALE_SID", null)))
                .isEqualTo("tibero://10.0.0.9:8629/tibero_db");
        assertThat(DbSourceDisplay.url(new Coordinate(
                DbType.DUCKDB, null, null, "/data/warehouse.duckdb", "STALE_SID", null)))
                .isEqualTo("duckdb:///data/warehouse.duckdb");
        assertThat(DbSourceDisplay.customerLabels(List.of(
                new Coordinate(DbType.TIBERO, "10.0.0.9", 8629, "tibero_db", "STALE_SID", null),
                new Coordinate(DbType.DUCKDB, null, null, "/data/warehouse.duckdb", "STALE_SID", null))))
                .containsExactly("tibero_db", "warehouse.duckdb");
    }

    @Test
    @DisplayName("방언 토큰이 아니라 db_type 으로 시작한다 — 실행 토큰은 서로 다른 소스를 한 이름으로 뭉갠다")
    void schemeIsDbType_notExecutionDialect() {
        String maria = DbSourceDisplay.url(new Coordinate(DbType.MARIA, "h", null, "d", null, null));
        String mysql = DbSourceDisplay.url(new Coordinate(DbType.MYSQL, "h", null, "d", null, null));

        assertThat(DbType.MARIA.toDialect())
                .as("전제: 이 둘은 실행 방언 토큰이 같다")
                .isEqualTo(DbType.MYSQL.toDialect());
        assertThat(maria).isNotEqualTo(mysql);
        assertThat(maria).startsWith("maria://");
    }

    @Test
    @DisplayName("겹치는 줄에만 기본 schema 가 붙는다")
    void schemaIsPromoted_onlyWhenLinesCollide() {
        List<String> labels = DbSourceDisplay.labels(List.of(
                new Coordinate(DbType.POSTGRESQL, "h", 5432, "db", null, "sales"),
                new Coordinate(DbType.POSTGRESQL, "h", 5432, "db", null, "hr"),
                new Coordinate(DbType.MYSQL, "h", 3306, "other", null, "app")));

        assertThat(labels).containsExactly(
                "postgresql://h:5432/db?schema=sales",
                "postgresql://h:5432/db?schema=hr",
                "mysql://h:3306/other");
    }

    @Test
    @DisplayName("고객용 이름은 DB 이름만이다 — 파일 기반 소스는 경로를 뗀 파일 이름")
    void customerLabel_isTheNameOnly() {
        assertThat(DbSourceDisplay.customerLabels(List.of(
                new Coordinate(DbType.POSTGRESQL, "10.0.0.5", 5432, "local-llm-proc", null, null),
                new Coordinate(DbType.ORACLE, "10.0.0.9", 1521, "ignored_db", "ORCL", null),
                new Coordinate(DbType.DUCKDB, null, null, "/data/warehouse.duckdb", null, null))))
                .containsExactly("local-llm-proc", "ORCL", "warehouse.duckdb");
    }

    @Test
    @DisplayName("이름 슬롯이 비어도 host 로 내려가지 않는다 — schema, 그것도 없으면 db 종류")
    void customerLabel_neverFallsBackToHost() {
        assertThat(DbSourceDisplay.customerLabels(List.of(
                new Coordinate(DbType.POSTGRESQL, "10.0.0.5", 5432, null, null, "sales"),
                new Coordinate(DbType.BIGQUERY, null, null, null, null, null))))
                .containsExactly("sales", "bigquery");
    }

    @Test
    @DisplayName("겹치는 고객용 이름에도 구분자를 붙이지 않는다 — schema 도 순번도 이름만")
    void collidingCustomerNames_stayNameOnly() {
        List<String> labels = DbSourceDisplay.customerLabels(List.of(
                new Coordinate(DbType.POSTGRESQL, "a", 5432, "proc", null, "sales"),
                new Coordinate(DbType.POSTGRESQL, "b", 5432, "proc", null, "hr"),
                new Coordinate(DbType.POSTGRESQL, "c", 5432, "dup", null, null),
                new Coordinate(DbType.POSTGRESQL, "d", 5432, "dup", null, null),
                new Coordinate(DbType.MYSQL, "e", 3306, "other", null, null)));

        assertThat(labels).containsExactly("proc", "proc", "dup", "dup", "other");
    }
}
