package com.daquv.quvi.migration;

import com.daquv.quvi.service.sl.expr.SlExprFingerprint;
import liquibase.database.core.H2Database;
import liquibase.database.jvm.JdbcConnection;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — expr identity 중복을 합치는 이행은 measure / anchor / axis 를 잃지 않는다.
 *
 * <p>잠그는 주장:
 * <ul>
 *   <li>한 version 안에서 expr identity(바깥 공백만 뺀 expr)가 같은 expression·join 은 가장 작은 id 하나만 남고,
 *       다른 version 의 같은 expr 은 건드리지 않는다. 남은 행에는 (version, 지문) 중복이 없다.</li>
 *   <li>사라지는 expression 을 가리키던 ref 는 생존 expression 으로 옮겨지고, 생존 쪽 ref 가 이미 있으면 그 자식이
 *       생존 ref 로 옮겨진다 — 같은 context 에 이미 있던 자식만 중복으로 지워진다.</li>
 *   <li>두 번 돌려도 결과가 같다.</li>
 * </ul>
 *
 * <p>이행 당시의 형상을 손으로 세운다 — 이 표들은 뒤 version 에서 사라져 master 를 적용해서는 만들 수 없다.
 * unique 제약은 그대로 두어 순서를 어기면 이행이 예외로 멈추게 한다.
 */
class SlExprFingerprintBackfillMigrationTest {

    private Connection connection;

    @BeforeEach
    void setUp() throws Exception {
        connection = DriverManager.getConnection(
                "jdbc:h2:mem:sl-expr-fingerprint-backfill;DB_CLOSE_DELAY=-1;MODE=PostgreSQL", "sa", "");
        exec("CREATE TABLE quvi_semantic_expression (expression_id BIGINT PRIMARY KEY, version_id BIGINT,"
                + " name VARCHAR(255), expr VARCHAR(4000), expr_fingerprint VARCHAR(64))");
        exec("CREATE TABLE quvi_semantic_join (join_id BIGINT PRIMARY KEY, version_id BIGINT,"
                + " expr VARCHAR(2000), expr_fingerprint VARCHAR(64))");
        exec("CREATE TABLE quvi_analytic_ref (analytic_ref_id BIGINT PRIMARY KEY, version_id BIGINT,"
                + " ref_kind VARCHAR(20), ref_id BIGINT,"
                + " CONSTRAINT uq_qar_version_kind_ref UNIQUE (version_id, ref_kind, ref_id))");
        exec("CREATE TABLE quvi_analysis_context_measure (context_measure_id BIGINT PRIMARY KEY,"
                + " context_id BIGINT, ref_id BIGINT, sort_order INT)");
        exec("CREATE TABLE quvi_analysis_context_anchor (context_anchor_id BIGINT PRIMARY KEY,"
                + " context_id BIGINT, ref_id BIGINT, CONSTRAINT uq_qaca_context UNIQUE (context_id))");
        exec("CREATE TABLE quvi_analysis_axis (axis_id BIGINT PRIMARY KEY, context_id BIGINT, ref_id BIGINT,"
                + " priority INT)");
        exec("CREATE TABLE quvi_text_store (entity_type VARCHAR(30), entity_id VARCHAR(255),"
                + " field_name VARCHAR(30), seq INT, content VARCHAR(4000))");

        // version 1: 10·11·12 는 같은 identity(11 은 바깥 공백만 다르다), 40·41 도 같다. version 2 의 20 은 남의 것.
        exec("INSERT INTO quvi_semantic_expression (expression_id, version_id, name, expr) VALUES "
                + "(10, 1, 'total', 'SUM(amount)'), (11, 1, 'total_dup', '  SUM(amount) '),"
                + " (12, 1, 'total_dup2', 'SUM(amount)'), (13, 1, 'cnt', 'COUNT(*)'),"
                + " (40, 1, 'avg', 'AVG(amount)'), (41, 1, 'avg_dup', 'AVG(amount)'),"
                + " (50, 1, 'blank', '   '), (20, 2, 'total', 'SUM(amount)')");
        exec("INSERT INTO quvi_text_store VALUES ('EXPRESSION', '10', 'sql', 0, 'keep'),"
                + " ('EXPRESSION', '11', 'sql', 0, 'drop')");
        exec("INSERT INTO quvi_semantic_join (join_id, version_id, expr) VALUES "
                + "(30, 1, 'a.id = b.id'), (31, 1, ' a.id = b.id'), (32, 1, 'a.id = c.id'), (33, 2, 'a.id = b.id')");

        // 100 은 생존 expression 의 ref, 101·102 는 사라질 expression 의 ref. 41 의 ref 103 은 생존 쪽 ref 가 없다.
        // 104 는 ELEMENT ref 라 ref_id 가 11 이어도 expression 과 무관하다.
        exec("INSERT INTO quvi_analytic_ref VALUES (100, 1, 'EXPRESSION', 10), (101, 1, 'EXPRESSION', 11),"
                + " (102, 1, 'EXPRESSION', 12), (103, 1, 'EXPRESSION', 41), (104, 1, 'ELEMENT', 11),"
                + " (200, 2, 'EXPRESSION', 20)");
        // context 500 에는 101 만, 501 에는 100 과 101 이 함께 — 501 의 101 measure 만 중복이다.
        exec("INSERT INTO quvi_analysis_context_measure VALUES (1, 500, 101, 0), (2, 501, 100, 0),"
                + " (3, 501, 101, 1), (4, 503, 102, 0)");
        // anchor 는 context 당 하나 — 501 의 102 anchor 는 옮길 자리에 이미 100 이 없으니 옮겨진다.
        exec("INSERT INTO quvi_analysis_context_anchor VALUES (1, 500, 101), (2, 501, 102), (3, 502, 100)");
        exec("INSERT INTO quvi_analysis_axis VALUES (1, 502, 101, 0), (2, 502, 100, 1), (3, 504, 102, 0)");
    }

    @AfterEach
    void tearDown() throws Exception {
        exec("DROP ALL OBJECTS");
        connection.close();
    }

    @Test
    void duplicatesConvergeOnTheSmallestId_andNoRefChildIsLost() throws Exception {
        run();

        assertThat(rows("SELECT version_id || ':' || expression_id FROM quvi_semantic_expression"
                + " ORDER BY version_id, expression_id"))
                .as("같은 version 의 같은 identity 는 가장 작은 id 하나 — 다른 version 과 identity 없는 행은 그대로")
                .containsExactly("1:10", "1:13", "1:40", "1:50", "2:20");
        assertThat(rows("SELECT entity_id FROM quvi_text_store WHERE entity_type = 'EXPRESSION'"))
                .containsExactly("10");
        assertThat(rows("SELECT version_id || ':' || join_id FROM quvi_semantic_join ORDER BY version_id, join_id"))
                .containsExactly("1:30", "1:32", "2:33");

        assertThat(rows("SELECT analytic_ref_id || ':' || ref_kind || ':' || ref_id FROM quvi_analytic_ref"
                + " ORDER BY analytic_ref_id"))
                .as("생존 쪽 ref 가 없으면 ref 자체가 옮겨지고, 있으면 빈 ref 가 지워진다")
                .containsExactly("100:EXPRESSION:10", "103:EXPRESSION:40", "104:ELEMENT:11", "200:EXPRESSION:20");

        assertThat(rows("SELECT context_id || ':' || ref_id FROM quvi_analysis_context_measure ORDER BY context_id"))
                .as("measure 는 생존 ref 로 옮겨지고, 같은 context 에 이미 있던 것만 하나로 접힌다")
                .containsExactly("500:100", "501:100", "503:100");
        assertThat(rows("SELECT context_id || ':' || ref_id FROM quvi_analysis_context_anchor ORDER BY context_id"))
                .containsExactly("500:100", "501:100", "502:100");
        assertThat(rows("SELECT context_id || ':' || ref_id FROM quvi_analysis_axis ORDER BY context_id, priority"))
                .containsExactly("502:100", "504:100");
        assertThat(rows("SELECT COUNT(*) FROM quvi_analysis_context_measure m"
                + " LEFT JOIN quvi_analytic_ref r ON r.analytic_ref_id = m.ref_id WHERE r.analytic_ref_id IS NULL"))
                .as("지워진 ref 를 가리키는 자식이 남으면 화면에서 조용히 사라진다")
                .containsExactly("0");
    }

    @Test
    void fingerprintsAreFilled_andNoVersionFingerprintDuplicateRemains() throws Exception {
        run();

        assertThat(rows("SELECT expr_fingerprint FROM quvi_semantic_expression WHERE expression_id = 10"))
                .containsExactly(SlExprFingerprint.of("SUM(amount)"));
        assertThat(rows("SELECT COALESCE(expr_fingerprint, 'none') FROM quvi_semantic_expression"
                + " WHERE expression_id = 50"))
                .as("identity 가 없는 행은 지문도 없다")
                .containsExactly("none");
        for (String table : List.of("quvi_semantic_expression", "quvi_semantic_join")) {
            assertThat(rows("SELECT COUNT(*) FROM (SELECT version_id, expr_fingerprint FROM " + table
                    + " WHERE expr_fingerprint IS NOT NULL GROUP BY version_id, expr_fingerprint"
                    + " HAVING COUNT(*) > 1) d"))
                    .as("뒤따르는 unique 제약 changeset 은 중복이 하나라도 남으면 배포를 멈춘다 — " + table)
                    .containsExactly("0");
        }
    }

    @Test
    void runningTwice_changesNothing() throws Exception {
        run();
        List<String> afterFirst = snapshot();

        run();

        assertThat(snapshot()).isEqualTo(afterFirst);
    }

    private void run() throws Exception {
        H2Database database = new H2Database();
        database.setConnection(new JdbcConnection(connection));
        new SlExprFingerprintBackfillMigration().execute(database);
    }

    private List<String> snapshot() throws Exception {
        List<String> out = new ArrayList<>();
        out.addAll(rows("SELECT expression_id || ':' || COALESCE(expr_fingerprint, '-')"
                + " FROM quvi_semantic_expression ORDER BY expression_id"));
        out.addAll(rows("SELECT join_id || ':' || COALESCE(expr_fingerprint, '-')"
                + " FROM quvi_semantic_join ORDER BY join_id"));
        out.addAll(rows("SELECT analytic_ref_id || ':' || ref_id FROM quvi_analytic_ref ORDER BY analytic_ref_id"));
        for (String child : List.of("quvi_analysis_context_measure", "quvi_analysis_context_anchor",
                "quvi_analysis_axis")) {
            out.addAll(rows("SELECT '" + child + ":' || context_id || ':' || ref_id FROM " + child
                    + " ORDER BY context_id, ref_id"));
        }
        out.addAll(rows("SELECT entity_id FROM quvi_text_store ORDER BY entity_id"));
        return out;
    }

    private void exec(String sql) throws Exception {
        try (Statement st = connection.createStatement()) {
            st.execute(sql);
        }
    }

    private List<String> rows(String sql) throws Exception {
        List<String> out = new ArrayList<>();
        try (Statement st = connection.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) out.add(String.valueOf(rs.getObject(1)));
        }
        return out;
    }
}
