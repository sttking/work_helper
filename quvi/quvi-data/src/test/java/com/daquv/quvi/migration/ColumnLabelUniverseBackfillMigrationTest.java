package com.daquv.quvi.migration;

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
 * Purpose: property — 라벨 축 이전의 수량적 보증. domain 하나가 Universe 여럿에 걸리면 <b>행이
 * Universe 수만큼</b> 되고, 반대로 여럿이 한 Universe 로 모여도 <b>라벨은 한 건도 사라지지 않는다</b>
 * (고르는 일은 읽기 경로의 {@code ColumnLabel.PRECEDENCE} 몫이다). 후보는 게이트 장부라 예외로
 * 합쳐진다 — 증거가 쪼개지면 같은 관측량으로 승격이 안 되기 때문이다.
 *
 * <p>함께 잠그는 것: 재실행해도 결과가 같다.
 *
 * <p>boundary — 실제 JDBC(H2)에 대고 마이그레이션을 그대로 돌린다. 복제가 id 를 컬럼 DEFAULT 에
 * 맡기는 배관이라 SQL 을 태워야만 도는지 알 수 있다.
 */
class ColumnLabelUniverseBackfillMigrationTest {

    private Connection connection;

    @BeforeEach
    void setUp() throws Exception {
        connection = DriverManager.getConnection(
                "jdbc:h2:mem:column-label-universe;DB_CLOSE_DELAY=-1;MODE=PostgreSQL", "sa", "");
        try (Statement st = connection.createStatement()) {
            st.execute("CREATE SEQUENCE seq_quvi_column_label START WITH 100 INCREMENT BY 1");
            st.execute("CREATE TABLE quvi_user (user_id VARCHAR(100) PRIMARY KEY, domain_name VARCHAR(100))");
            st.execute("CREATE TABLE quvi_setting (id BIGINT PRIMARY KEY,"
                    + " user_id VARCHAR(100), universe_id BIGINT)");
            st.execute("CREATE TABLE quvi_column_label ("
                    + "id BIGINT DEFAULT NEXT VALUE FOR seq_quvi_column_label PRIMARY KEY,"
                    + " column_name VARCHAR(255) NOT NULL, label VARCHAR(500) NOT NULL,"
                    + " display_type VARCHAR(20) NOT NULL, domain_name VARCHAR(100),"
                    + " universe_id BIGINT, status VARCHAR(20) NOT NULL,"
                    + " created_at TIMESTAMP, updated_at TIMESTAMP,"
                    + " reviewed_by VARCHAR(100), reviewed_at TIMESTAMP)");
            st.execute("CREATE TABLE quvi_column_label_candidate ("
                    + "id BIGINT PRIMARY KEY, domain_name VARCHAR(100), universe_id BIGINT,"
                    + " column_name VARCHAR(255) NOT NULL, label_hash VARCHAR(64) NOT NULL,"
                    + " label VARCHAR(500) NOT NULL, promoted_at TIMESTAMP,"
                    + " created_at TIMESTAMP NOT NULL, updated_at TIMESTAMP)");
            st.execute("CREATE TABLE quvi_column_label_evidence ("
                    + "id BIGINT PRIMARY KEY, candidate_id BIGINT NOT NULL,"
                    + " obs_hash VARCHAR(64) NOT NULL, score DECIMAL(9,4) NOT NULL,"
                    + " created_at TIMESTAMP NOT NULL)");
        }
    }

    @AfterEach
    void tearDown() throws Exception {
        try (Statement st = connection.createStatement()) {
            st.execute("DROP ALL OBJECTS");
        }
        connection.close();
    }

    @Test
    void domainWithOneUniverse_isFilledInPlace() throws Exception {
        user("u1", "acme");
        setting(1, "u1", 10L);
        label("sale_amt", "매출액", "acme", "ACTIVE", null);

        run();

        assertThat(query("SELECT universe_id FROM quvi_column_label")).containsExactly("10");
        assertThat(count("quvi_column_label")).isEqualTo(1);
    }

    /** 한 행이 여러 Universe 를 동시에 서비스하고 있었으므로, 하나를 고르면 나머지가 라벨을 잃는다. */
    @Test
    void domainSpanningTwoUniverses_isCopiedIntoEach() throws Exception {
        user("u1", "acme");
        user("u2", "acme");
        setting(1, "u1", 10L);
        setting(2, "u2", 20L);
        label("sale_amt", "매출액", "acme", "ACTIVE", null);

        run();

        assertThat(count("quvi_column_label")).isEqualTo(2);
        assertThat(query("SELECT universe_id FROM quvi_column_label ORDER BY universe_id"))
                .containsExactly("10", "20");
        assertThat(query("SELECT DISTINCT label FROM quvi_column_label")).containsExactly("매출액");
    }

    /** domain 이 한 Universe 로 모여도 라벨은 안 지운다 — 어느 쪽을 보여줄지는 읽기 경로가 고른다. */
    @Test
    void domainsMergingIntoOneUniverse_keepEveryLabel() throws Exception {
        user("u1", "acme");
        user("u2", "globex");
        setting(1, "u1", 10L);
        setting(2, "u2", 10L);
        label("sale_amt", "자동라벨", "acme", "ACTIVE", "auto-gate");
        label("sale_amt", "사람라벨", "globex", "ACTIVE", "admin");

        run();

        assertThat(query("SELECT label FROM quvi_column_label ORDER BY label"))
                .containsExactly("사람라벨", "자동라벨");
        assertThat(query("SELECT DISTINCT universe_id FROM quvi_column_label")).containsExactly("10");
    }

    /** 사용자별 Setting 이 없는 common 모드 — 배포에 Universe 가 하나뿐이면 그것이 답이다. */
    @Test
    void commonSettingMode_fallsBackToTheOnlyUniverse() throws Exception {
        user("u1", "acme");
        setting(1, null, 10L);
        label("sale_amt", "매출액", "acme", "ACTIVE", null);

        run();

        assertThat(query("SELECT universe_id FROM quvi_column_label")).containsExactly("10");
    }

    /** 답이 없으면 손대지 않는다 — 못 채운 행은 로그로 세고, 처리는 사람이 정한다. */
    @Test
    void domainWithNoUniverse_isLeftUntouched() throws Exception {
        user("u1", "acme");
        user("u2", "globex");
        setting(1, "u1", 10L);
        setting(2, "u2", 20L);
        label("sale_amt", "매출액", "unknown-domain", "ACTIVE", null);

        run();

        assertThat(query("SELECT universe_id FROM quvi_column_label")).containsExactly((String) null);
    }

    /** 후보만은 합친다 — 증거가 둘로 갈리면 consensus 가 반씩 쪼개져 승격이 안 된다. */
    @Test
    void candidateDuplicates_mergeEvidenceIntoTheSurvivor() throws Exception {
        user("u1", "acme");
        user("u2", "globex");
        setting(1, "u1", 10L);
        setting(2, "u2", 10L);
        candidate(1, "acme", "sale_amt", "hash-a", "2026-01-01 00:00:00");
        candidate(2, "globex", "sale_amt", "hash-a", "2026-02-01 00:00:00");
        evidence(11, 1);
        evidence(12, 2);

        run();

        assertThat(count("quvi_column_label_candidate")).isEqualTo(1);
        assertThat(query("SELECT id FROM quvi_column_label_candidate")).containsExactly("2");
        assertThat(query("SELECT DISTINCT candidate_id FROM quvi_column_label_evidence"))
                .containsExactly("2");
    }

    @Test
    void rerunning_changesNothing() throws Exception {
        user("u1", "acme");
        user("u2", "acme");
        setting(1, "u1", 10L);
        setting(2, "u2", 20L);
        label("sale_amt", "매출액", "acme", "ACTIVE", null);

        run();
        List<String> afterFirst = query("SELECT id || ':' || universe_id FROM quvi_column_label ORDER BY id");
        run();

        assertThat(query("SELECT id || ':' || universe_id FROM quvi_column_label ORDER BY id"))
                .isEqualTo(afterFirst);
    }

    // ── fixtures ──

    private void user(String userId, String domain) throws Exception {
        exec("INSERT INTO quvi_user VALUES ('" + userId + "', '" + domain + "')");
    }

    private void setting(int id, String userId, Long universeId) throws Exception {
        exec("INSERT INTO quvi_setting VALUES (" + id + ", "
                + (userId == null ? "NULL" : "'" + userId + "'") + ", " + universeId + ")");
    }

    private void label(String column, String label, String domain, String status, String reviewedBy)
            throws Exception {
        exec("INSERT INTO quvi_column_label (column_name, label, display_type, domain_name, status,"
                + " created_at, updated_at, reviewed_by) VALUES ('" + column + "', '" + label
                + "', 'text', '" + domain + "', '" + status + "', CURRENT_TIMESTAMP,"
                + " CURRENT_TIMESTAMP, " + (reviewedBy == null ? "NULL" : "'" + reviewedBy + "'") + ")");
    }

    private void candidate(long id, String domain, String column, String labelHash, String updatedAt)
            throws Exception {
        exec("INSERT INTO quvi_column_label_candidate (id, domain_name, column_name, label_hash,"
                + " label, created_at, updated_at) VALUES (" + id + ", '" + domain + "', '" + column
                + "', '" + labelHash + "', 'label', CURRENT_TIMESTAMP, TIMESTAMP '" + updatedAt + "')");
    }

    private void evidence(long id, long candidateId) throws Exception {
        exec("INSERT INTO quvi_column_label_evidence VALUES (" + id + ", " + candidateId
                + ", 'obs', 1.0, CURRENT_TIMESTAMP)");
    }

    private void run() throws Exception {
        H2Database database = new H2Database();
        database.setConnection(new JdbcConnection(connection));
        new ColumnLabelUniverseBackfillMigration().execute(database);
    }

    private void exec(String sql) throws Exception {
        try (Statement st = connection.createStatement()) {
            st.execute(sql);
        }
    }

    private long count(String table) throws Exception {
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM " + table)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private List<String> query(String sql) throws Exception {
        List<String> values = new ArrayList<>();
        try (Statement st = connection.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) values.add(rs.getString(1));
        }
        return values;
    }
}
