package com.daquv.quvi.migration;

import com.daquv.quvi.fixture.LiquibaseApply;
import liquibase.Liquibase;
import liquibase.database.Database;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-11-19 PostgreSQL 테스트 서버에서 metrics_json 이동 changeset 이 이동은 끝내고 같은 changeset 의
 *          컬럼 삭제에서 "being used by active queries in this session" 으로 실패해 기동이 멈췄다(#5357).
 *          H2 는 이 검사가 없어 {@link QueryGuardRunMetricsToTextStoreChangesetTest} 로는 안 보인다.
 *
 *          실행: `docker-compose.dialect-it.yml` (postgres 서비스 + Failsafe `-Dgroups=dialect`).
 *          호스트는 `DIALECT_POSTGRES_HOST` (기본 compose 서비스명). 다른 dialect test 와 testdb 를 나눠 쓰므로 자기 schema 에서 돈다.
 */
@Tag("dialect")
class QueryGuardRunMetricsMoveSeamIntegrationTest {

    private static final String CHANGELOG = "db/changelog/v2.19.5/db.changelog-v2.19.5.xml";
    private static final String SCHEMA = "yaja_metrics_move";
    // 이동이 쪽(500 행)을 여러 번 넘기게 — 실패한 서버는 9469 행이었다.
    private static final int ROWS = 1234;

    @Test
    void movesManyRowsAndDropsTheColumnOnPostgres() throws Exception {
        String host = System.getenv().getOrDefault("DIALECT_POSTGRES_HOST",
                System.getProperty("dialect.postgres.host", "postgres"));
        try (Connection admin = DriverManager.getConnection(
                "jdbc:postgresql://" + host + ":5432/testdb", "testuser", "testpw")) {
            exec(admin, "DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
            exec(admin, "CREATE SCHEMA " + SCHEMA);
        }
        try (Connection conn = DriverManager.getConnection(
                "jdbc:postgresql://" + host + ":5432/testdb?currentSchema=" + SCHEMA, "testuser", "testpw")) {
            exec(conn, "CREATE TABLE quvi_yaja_pipeline_run ("
                    + "id BIGINT NOT NULL PRIMARY KEY, run_id VARCHAR(64) NOT NULL, "
                    + "metrics_json VARCHAR(4000))");
            exec(conn, "CREATE TABLE quvi_text_store ("
                    + "entity_type VARCHAR(30) NOT NULL, entity_id VARCHAR(255) NOT NULL, "
                    + "field_name VARCHAR(30) NOT NULL, seq INT NOT NULL, content VARCHAR(4000), "
                    + "PRIMARY KEY (entity_type, entity_id, field_name, seq))");
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO quvi_yaja_pipeline_run (id, run_id, metrics_json) VALUES (?, 'run-1', ?)")) {
                for (int id = 1; id <= ROWS; id++) {
                    ps.setLong(1, id);
                    ps.setString(2, "[{\"dbConnectionId\":" + id + "}]");
                    ps.addBatch();
                }
                ps.executeBatch();
            }

            Database database = DatabaseFactory.getInstance()
                    .findCorrectDatabaseImplementation(new JdbcConnection(conn));
            database.setDefaultSchemaName(SCHEMA);
            LiquibaseApply.serialized(() ->
                    new Liquibase(CHANGELOG, new ClassLoaderResourceAccessor(), database).update(""));

            assertThat(count(conn, "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = '"
                    + SCHEMA + "' AND table_name = 'quvi_yaja_pipeline_run' AND column_name = 'metrics_json'"))
                    .isZero();
            assertThat(count(conn, "SELECT COUNT(*) FROM quvi_text_store WHERE entity_type = 'YAJA_PIPELINE_RUN'"
                    + " AND field_name = 'metrics_json'")).isEqualTo(ROWS);
        }
    }

    private static void exec(Connection conn, String sql) throws Exception {
        try (Statement st = conn.createStatement()) {
            st.execute(sql);
        }
    }

    private static long count(Connection conn, String sql) throws Exception {
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getLong(1);
        }
    }
}
