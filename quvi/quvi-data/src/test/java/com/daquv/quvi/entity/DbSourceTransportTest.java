package com.daquv.quvi.entity;

import com.daquv.quvi.fixture.ConnectionFixtures;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — DbSource.transport() 분류자 진리표(2 직교 축 → 3 transport)와
 * 파생 술어 정합의 회귀 신호. JDBC/PROXY/BIGQUERY 라우팅 결정의 단일 진실원이므로 체크 순서
 * 뒤바뀜(PROXY>BIGQUERY 우선순위)·null 처리 회귀를 잠근다. 순수 input→output (Spring·mock 없음).
 *
 * Rule: PX-A2, PX-A3, PX-I1
 */
class DbSourceTransportTest {

    @Test
    @DisplayName("PROXY transport는 dbType과 무관하게 PROXY로 분류된다 (PROXY > BIGQUERY 우선순위)")
    void proxyTransportWinsOverBigQueryDialect() {
        // Given: PROXY transport + BIGQUERY dialect (충돌 조합)
        DbSource conn = ConnectionFixtures.createProxyConnectionWithDbType(DbType.BIGQUERY);

        // When / Then: 우선순위상 PROXY가 이긴다 — gateway로 가야 하며 BigQuery SDK로 새면 안 된다.
        assertThat(conn.transport()).isEqualTo(DbTransport.PROXY);
        assertThat(conn.isProxy()).isTrue();
        assertThat(conn.isBigQuery()).isFalse();
    }

    @Test
    @DisplayName("JDBC transport + BIGQUERY dialect → BIGQUERY")
    void bigQueryDialectWithJdbcTransportIsBigQuery() {
        // Given: JDBC transport + BIGQUERY dialect
        DbSource conn = ConnectionFixtures.createConnection(10L, DbType.BIGQUERY);

        // When / Then
        assertThat(conn.transport()).isEqualTo(DbTransport.BIGQUERY);
        assertThat(conn.isBigQuery()).isTrue();
        assertThat(conn.isProxy()).isFalse();
    }

    @Test
    @DisplayName("일반 JDBC dialect → JDBC, 나눠 읽기·Query Guard 측정 실행 모두 지원")
    void plainJdbcSupportsJdbcCapabilities() {
        // Given: JDBC transport + 일반 dialect
        DbSource conn = ConnectionFixtures.createConnection(11L, DbType.POSTGRESQL);

        // When / Then
        assertThat(conn.transport()).isEqualTo(DbTransport.JDBC);
        assertThat(conn.supports(DbTransport.Operation.STREAM)).isTrue();
        assertThat(conn.supports(DbTransport.Operation.MEASURED_EXECUTION)).isTrue();
    }

    @Test
    @DisplayName("connectionType이 null이면 NPE 없이 JDBC로 기본 분류된다")
    void nullConnectionTypeDefaultsToJdbc() {
        // Given: connectionType 미설정 — 영속 행에 null 가능 (DbSourceService가 JDBC로 기본화).
        DbSource conn = DbSource.builder()
                .dbType(DbType.POSTGRESQL)
                .build();

        // When / Then: 분류자는 null을 JDBC로 흡수해야 한다 (transport 분기 어디서도 NPE 금지).
        assertThat(conn.transport()).isEqualTo(DbTransport.JDBC);
    }

    @Test
    @DisplayName("usesProxyCatalogQualifier: PROXY + {BigQuery,Snowflake,Databricks}만 true (dbType enum 게이트)")
    void usesProxyCatalogQualifier_gatesProxyPlus3partByEnum() {
        // PROXY + 3-part catalog dialect → true
        assertThat(ConnectionFixtures.createProxyConnectionWithDbType(DbType.BIGQUERY)
                .usesProxyCatalogQualifier()).isTrue();
        assertThat(ConnectionFixtures.createProxyConnectionWithDbType(DbType.SNOWFLAKE)
                .usesProxyCatalogQualifier()).isTrue();
        // 방언 토큰은 db_type 을 유일하게 식별하지 못한다(DB2·REDSHIFT 가 같은 토큰) — enum 으로 잡는다
        assertThat(ConnectionFixtures.createProxyConnectionWithDbType(DbType.DATABRICKS)
                .usesProxyCatalogQualifier()).isTrue();

        // PROXY지만 catalog 미대상 dialect → false
        assertThat(ConnectionFixtures.createProxyConnectionWithDbType(DbType.POSTGRESQL)
                .usesProxyCatalogQualifier()).isFalse();
        assertThat(ConnectionFixtures.createProxyConnectionWithDbType(DbType.MSSQL)
                .usesProxyCatalogQualifier()).isFalse();

        // BigQuery지만 JDBC transport(=PROXY 아님) → false
        assertThat(ConnectionFixtures.createConnection(20L, DbType.BIGQUERY)
                .usesProxyCatalogQualifier()).isFalse();
    }

    @Test
    @DisplayName("PROXY: Query Guard 메타데이터(스키마) 수집은 지원, streaming·질의실행(분포/execute)은 JDBC 전용이라 미지원")
    void customSupportsMetadataButNotJdbcOnlyCapabilities() {
        // Given: PROXY transport (일반 dialect)
        DbSource custom = ConnectionFixtures.createProxyConnection();

        // When / Then: 두-개념-분리 — 메타데이터(스키마)는 gateway /schema 로 수집(true),
        // 분포 샘플링/예상질의 실행은 살아있는 JDBC 전제라 clean-skip(false).
        assertThat(custom.transport()).isEqualTo(DbTransport.PROXY);
        assertThat(custom.supports(DbTransport.Operation.MEASURED_EXECUTION)).isFalse();
        assertThat(custom.supports(DbTransport.Operation.STREAM)).isFalse();
    }

    @Test
    @DisplayName("BIGQUERY: SDK 로 붙어도 나눠 읽기·상한·취소·기본 schema·Query Guard 측정 실행을 한다 — 빠지는 것은 session 신원 전환뿐")
    void bigQuerySupportsWhatItsSdkCan() {
        // Given: JDBC transport + BIGQUERY dialect → DbTransport.BIGQUERY
        DbSource bigQuery = ConnectionFixtures.createConnection(12L, DbType.BIGQUERY);

        assertThat(bigQuery.transport()).isEqualTo(DbTransport.BIGQUERY);
        assertThat(bigQuery.supports(DbTransport.Operation.STREAM)).isTrue();
        assertThat(bigQuery.supports(DbTransport.Operation.STATEMENT_TIMEOUT)).isTrue();
        assertThat(bigQuery.supports(DbTransport.Operation.CANCEL)).isTrue();
        assertThat(bigQuery.supports(DbTransport.Operation.DEFAULT_SCHEMA)).isTrue();
        assertThat(bigQuery.supports(DbTransport.Operation.MEASURED_EXECUTION)).isTrue();
        assertThat(bigQuery.supports(DbTransport.Operation.SESSION_SUBJECT_SWITCH)).isFalse();
    }
}
