package com.daquv.quvi.migration;

import com.daquv.quvi.fixture.LiquibaseApply;
import liquibase.Liquibase;
import liquibase.database.Database;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.lockservice.LockServiceFactory;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — Expression·Join 의 expr 이 컬럼에서 text_store 로 옮겨 가고 description 이 expr 앞 주석으로
 *          합쳐진다. 이행이 설명을 잃거나(옛 description 행이 남거나 합쳐지지 않음), 이름이 겹치거나, 4000 byte 를 넘는
 *          본문이 잘리면 배포가 데이터를 조용히 잃는다 — 옛 형상을 손으로 세우고 이 version 파일만 적용해 잠근다.
 *
 *          master 전체가 아니라 이 version 파일만 적용한다(20초). 대신 옛 형상은 여기서 세운다.
 */
class SemanticExprNameAndSqlStoreChangesetTest {

    private static final String CHANGELOG = "db/changelog/v2.15.1/db.changelog-v2.15.1.xml";

    @Test
    void exprMovesToTextStoreWithDescriptionAsLeadingCommentAndRowsGetNames() throws Exception {
        try (Connection conn = freshDatabase("expr_name_upgrade")) {
            createLegacyShape(conn);
            // expression: 설명은 text_store(description), 본문은 컬럼. version 10·11 에 같은 id 가 나란히 있다.
            exec(conn, "INSERT INTO quvi_semantic_expression (expression_id, version_id, expr, expr_fingerprint) VALUES "
                    + "(1, 10, 'SUM(amount)', 'fp1'), (1, 11, 'SUM(amount)', 'fp1'), (2, 10, 'COUNT(*)', 'fp2')");
            exec(conn, "INSERT INTO quvi_text_store (entity_type, entity_id, field_name, seq, content) VALUES "
                    + "('EXPRESSION', '10:1', 'description', 0, '합계 금액'), "
                    + "('EXPRESSION', '10:2', 'description', 0, '끝 표지 */ 포함')");
            // join: 설명이 컬럼
            exec(conn, "INSERT INTO quvi_semantic_join (join_id, version_id, expr, description, expr_fingerprint) VALUES "
                    + "(7, 10, 'LEFT JOIN t ON a = b', '주문 → 항목', 'jf1'), (8, 10, 'CROSS JOIN c', NULL, 'jf2')");

            apply(conn);

            assertThat(rows(conn, "SELECT version_id || ':' || expression_id || ':' || name FROM quvi_semantic_expression"
                    + " ORDER BY version_id, expression_id"))
                    .as("임시 이름은 id 로 만들어 (version_id, name) 이 겹치지 않는다")
                    .containsExactly("10:1:expression_1", "10:2:expression_2", "11:1:expression_1");
            assertThat(text(conn, "EXPRESSION", "10:1")).isEqualTo("/* 합계 금액 */\nSUM(amount)");
            assertThat(text(conn, "EXPRESSION", "11:1")).as("설명이 없는 행은 SQL 만").isEqualTo("SUM(amount)");
            assertThat(text(conn, "EXPRESSION", "10:2")).as("설명 속 주석 끝 표지는 띄워 일찍 닫히지 않는다")
                    .isEqualTo("/* 끝 표지 * / 포함 */\nCOUNT(*)");
            assertThat(count(conn, "quvi_text_store", "field_name = 'description' AND entity_type = 'EXPRESSION'"))
                    .as("옛 description 행은 합쳐진 뒤 남지 않는다").isZero();

            assertThat(rows(conn, "SELECT join_id || ':' || name FROM quvi_semantic_join ORDER BY join_id"))
                    .containsExactly("7:join_7", "8:join_8");
            assertThat(text(conn, "JOIN", "10:7")).isEqualTo("/* 주문 → 항목 */\nLEFT JOIN t ON a = b");
            assertThat(text(conn, "JOIN", "10:8")).isEqualTo("CROSS JOIN c");

            assertThat(columnExists(conn, "QUVI_SEMANTIC_EXPRESSION", "EXPR")).as("옛 컬럼은 지워진다").isFalse();
            assertThat(columnExists(conn, "QUVI_SEMANTIC_EXPRESSION", "EXPR_FINGERPRINT")).isFalse();
            assertThat(columnExists(conn, "QUVI_SEMANTIC_JOIN", "DESCRIPTION")).isFalse();
        }
    }

    @Test
    void bodyOverFourThousandBytesSurvivesChunking() throws Exception {
        try (Connection conn = freshDatabase("expr_name_long")) {
            createLegacyShape(conn);
            String sql = "CASE " + "WHEN a = 1 THEN 'x' ".repeat(150) + "END";
            exec(conn, "INSERT INTO quvi_semantic_expression (expression_id, version_id, expr, expr_fingerprint)"
                    + " VALUES (1, 10, '" + sql.replace("'", "''") + "', 'fp')");
            String description = "설명 ".repeat(1200);
            exec(conn, "INSERT INTO quvi_text_store (entity_type, entity_id, field_name, seq, content) VALUES "
                    + "('EXPRESSION', '10:1', 'description', 0, '" + description.substring(0, 1500) + "')");

            apply(conn);

            String expected = "/* " + description.substring(0, 1500).strip() + " */\n" + sql;
            assertThat(expected.getBytes(StandardCharsets.UTF_8).length).isGreaterThan(4000);
            assertThat(text(conn, "EXPRESSION", "10:1")).isEqualTo(expected);
        }
    }

    @Test
    void rerunLeavesAlreadyMigratedRowsAlone() throws Exception {
        try (Connection conn = freshDatabase("expr_name_rerun")) {
            createLegacyShape(conn);
            exec(conn, "INSERT INTO quvi_semantic_expression (expression_id, version_id, expr, expr_fingerprint)"
                    + " VALUES (1, 10, 'SUM(a)', 'fp')");

            apply(conn);
            String once = text(conn, "EXPRESSION", "10:1");
            exec(conn, "DELETE FROM databasechangelog");
            apply(conn);

            assertThat(text(conn, "EXPRESSION", "10:1")).isEqualTo(once).isEqualTo("SUM(a)");
            assertThat(rows(conn, "SELECT name FROM quvi_semantic_expression")).containsExactly("expression_1");
        }
    }

    // ===== helpers =====

    private static Connection freshDatabase(String name) throws Exception {
        return DriverManager.getConnection(
                "jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=-1;MODE=PostgreSQL", "sa", "");
    }

    /** 락을 강제로 풀고 적용한다 — 같은 커넥션에 두 번 불리는 경우(재실행)를 위해. */
    private static void apply(Connection conn) throws Exception {
        Database database = DatabaseFactory.getInstance()
                .findCorrectDatabaseImplementation(new JdbcConnection(conn));
        LiquibaseApply.serialized(() -> {
            LockServiceFactory.getInstance().getLockService(database).forceReleaseLock();
            new Liquibase(CHANGELOG, new ClassLoaderResourceAccessor(), database).update("");
        });
    }

    /** v2.15.0 까지의 옛 형상 — 이 changeset 이 보는 컬럼만 세운다. */
    private static void createLegacyShape(Connection conn) throws Exception {
        exec(conn, "CREATE TABLE quvi_semantic_expression ("
                + "expression_id BIGINT NOT NULL, version_id BIGINT NOT NULL, expr VARCHAR(4000), "
                + "expr_fingerprint VARCHAR(64), created_at TIMESTAMP, updated_at TIMESTAMP, "
                + "PRIMARY KEY (expression_id, version_id))");
        exec(conn, "ALTER TABLE quvi_semantic_expression ADD CONSTRAINT "
                + "uq_quvi_semantic_expression_version_id_expr_fingerprint UNIQUE (version_id, expr_fingerprint)");
        exec(conn, "CREATE TABLE quvi_semantic_join ("
                + "join_id BIGINT NOT NULL, version_id BIGINT NOT NULL, expr VARCHAR(2000) NOT NULL, "
                + "description VARCHAR(255), expr_fingerprint VARCHAR(64), created_at TIMESTAMP, updated_at TIMESTAMP, "
                + "PRIMARY KEY (join_id, version_id))");
        exec(conn, "ALTER TABLE quvi_semantic_join ADD CONSTRAINT "
                + "uq_quvi_semantic_join_version_id_expr_fingerprint UNIQUE (version_id, expr_fingerprint)");
        exec(conn, "CREATE TABLE quvi_text_store ("
                + "entity_type VARCHAR(30) NOT NULL, entity_id VARCHAR(255) NOT NULL, "
                + "field_name VARCHAR(100) NOT NULL, seq INT NOT NULL, content VARCHAR(4000), "
                + "PRIMARY KEY (entity_type, entity_id, field_name, seq))");
    }

    private static void exec(Connection conn, String sql) throws Exception {
        try (Statement st = conn.createStatement()) {
            st.execute(sql);
        }
    }

    private static String text(Connection conn, String type, String entityId) throws Exception {
        return String.join("", rows(conn, "SELECT content FROM quvi_text_store WHERE entity_type = '" + type
                + "' AND entity_id = '" + entityId + "' AND field_name = 'expr' ORDER BY seq"));
    }

    private static long count(Connection conn, String table, String where) throws Exception {
        return Long.parseLong(rows(conn, "SELECT COUNT(*) FROM " + table + " WHERE " + where).get(0));
    }

    private static boolean columnExists(Connection conn, String table, String column) throws Exception {
        return !rows(conn, "SELECT column_name FROM information_schema.columns WHERE table_name = '" + table
                + "' AND column_name = '" + column + "'").isEmpty();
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
