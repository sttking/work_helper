package com.daquv.quvi.migration;

import liquibase.Liquibase;
import liquibase.database.Database;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.lockservice.LockServiceFactory;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.fixture.LiquibaseApply;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — {@code quvi_yaja_pipeline_run.metrics_json} 을 지우기 전에 그 값이 text_store 로 빠짐없이
 *          옮겨진다: 조각을 이으면 원래 값과 같고, 조각마다 4000 byte 를 넘지 않으며, 값이 없던 row 에는 조각이 없다.
 *
 *          master 전체가 아니라 이 version 파일만 적용한다. 옛 형상은 여기서 손으로 세운다.
 */
class QueryGuardRunMetricsToTextStoreChangesetTest {

    private static final String CHANGELOG = "db/changelog/v2.19.5/db.changelog-v2.19.5.xml";

    @Test
    void metricsMoveWholeIntoTextStoreAndTheColumnGoes() throws Exception {
        // 한글은 UTF-8 3 byte — 글자 수 한도인 dialect 에서 4000 자 값은 4000 byte 를 넘는다.
        String multiByte = "\"" + "가".repeat(3990) + "\"";
        String small = "[{\"dbConnectionId\":1,\"revalidated\":3}]";
        try (Connection conn = freshDatabase("yaja_run_metrics_move")) {
            createShape(conn);
            insertRun(conn, 1, small);
            insertRun(conn, 2, multiByte);
            insertRun(conn, 3, null);

            apply(conn);

            assertThat(joined(conn, "1")).isEqualTo(small);
            assertThat(joined(conn, "2")).isEqualTo(multiByte);
            assertThat(joined(conn, "3")).isNull();
            assertThat(pieces(conn, "2")).hasSizeGreaterThan(1)
                    .allSatisfy(p -> assertThat(p.getBytes(StandardCharsets.UTF_8).length).isLessThanOrEqualTo(4000));
            assertThat(columns(conn)).doesNotContain("METRICS_JSON");
        }
    }

    @Test
    void freshInstallWithoutTheColumnPasses() throws Exception {
        try (Connection conn = freshDatabase("yaja_run_metrics_fresh")) {
            createShape(conn);
            exec(conn, "ALTER TABLE quvi_yaja_pipeline_run DROP COLUMN metrics_json");

            apply(conn);

            assertThat(rows(conn, "SELECT COUNT(*) FROM quvi_text_store")).containsExactly("0");
        }
    }

    // ===== helpers =====

    private static Connection freshDatabase(String name) throws Exception {
        return DriverManager.getConnection(
                "jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=-1;MODE=PostgreSQL", "sa", "");
    }

    private static void apply(Connection conn) throws Exception {
        Database database = DatabaseFactory.getInstance()
                .findCorrectDatabaseImplementation(new JdbcConnection(conn));
        LiquibaseApply.serialized(() -> {
            LockServiceFactory.getInstance().getLockService(database).forceReleaseLock();
            new Liquibase(CHANGELOG, new ClassLoaderResourceAccessor(), database).update("");
        });
    }

    /** 이 changeset 이 닿는 컬럼만 — 나머지 컬럼은 이동과 무관하다. */
    private static void createShape(Connection conn) throws Exception {
        exec(conn, "CREATE TABLE quvi_yaja_pipeline_run ("
                + "id BIGINT NOT NULL PRIMARY KEY, run_id VARCHAR(64) NOT NULL, "
                + "metrics_json VARCHAR(4000))");
        exec(conn, "CREATE TABLE quvi_text_store ("
                + "entity_type VARCHAR(30) NOT NULL, entity_id VARCHAR(255) NOT NULL, "
                + "field_name VARCHAR(30) NOT NULL, seq INT NOT NULL, content VARCHAR(4000), "
                + "PRIMARY KEY (entity_type, entity_id, field_name, seq))");
    }

    private static void insertRun(Connection conn, long id, String metrics) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO quvi_yaja_pipeline_run (id, run_id, metrics_json) VALUES (?, 'run-1', ?)")) {
            ps.setLong(1, id);
            ps.setString(2, metrics);
            ps.executeUpdate();
        }
    }

    private static List<String> pieces(Connection conn, String entityId) throws Exception {
        List<String> out = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT content FROM quvi_text_store WHERE entity_type = 'YAJA_PIPELINE_RUN'"
                        + " AND entity_id = ? AND field_name = 'metrics_json' ORDER BY seq")) {
            ps.setString(1, entityId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.add(rs.getString(1));
            }
        }
        return out;
    }

    private static String joined(Connection conn, String entityId) throws Exception {
        List<String> p = pieces(conn, entityId);
        return p.isEmpty() ? null : String.join("", p);
    }

    private static List<String> columns(Connection conn) throws Exception {
        return rows(conn, "SELECT UPPER(column_name) FROM information_schema.columns"
                + " WHERE UPPER(table_name) = 'QUVI_YAJA_PIPELINE_RUN'");
    }

    private static void exec(Connection conn, String sql) throws Exception {
        try (Statement st = conn.createStatement()) {
            st.execute(sql);
        }
    }

    private static List<String> rows(Connection conn, String sql) throws Exception {
        List<String> out = new ArrayList<>();
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                out.add(rs.getString(1));
            }
        }
        return out;
    }
}
