package com.daquv.quviagent.db;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.Database;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;

/**
 * boundary — agent 의 체인 ↔ 실제 DBMS. H2 시험({@link AgentChangelogTest})은 실제 엔진이 아니라 방언 결함을 못 본다. 이 IT 는
 * {@code DB_URL} 이 가리키는 <b>빈</b> 실제 DB 에 체인을 적용하고 표·추적 표·FK 없음·재적용 멱등을 본다.
 *
 * <p>실행: {@code script/integration-test.sh agent} 가 PostgreSQL·MySQL·MariaDB·Oracle·MSSQL 을 차례로 띄워 돌린다. 손으로는
 * {@code DB_URL=jdbc:postgresql://host/db DB_USER=u DB_PASS=p mvn test -Dgroups=dialect -Dtest=ChangelogApplyIT}. {@code DB_URL} 이
 * 없으면 건너뛴다 — 일반 빌드에서는 돌지 않는다(이름이 {@code *IT} 라 surefire 기본 포함 패턴에도 걸리지 않는다).
 *
 * Rule: MDV-I2, MDV-C5
 */
@Tag("dialect")
@EnabledIfEnvironmentVariable(named = "DB_URL", matches = ".+")
class ChangelogApplyIT {

    // quvi-data 가 먼저 사람 표·custom context 표를 만든 DB — 배포의 순서다.
    private static final String CHANGELOG = "db/changelog-with-quvi.xml";
    private static final String TRACKING = "quring_databasechangelog";
    private static final String TRACKING_LOCK = "quring_databasechangeloglock";

    @Test
    void freshApplyCreatesTheTablesAndIsIdempotent() throws Exception {
        try (Connection conn = connect()) {
            liquibase(conn).update(new Contexts(), new LabelExpression());

            assertThat(tables(conn)).contains("quring_workflow_token", "quring_audit_log",
                    "quring_session", "quring_session_member",
                    "quring_workflow", "quring_node", "quring_generation", "quring_event",
                    "quring_text_store",
                    "quring_instance", "quring_active_instance", "quring_lease", "quring_instance_message",
                    "quring_confirmation", "quring_app", "quring_app_bundle",
                    "quring_sandbox", TRACKING, TRACKING_LOCK);
            assertThat(tables(conn)).as("프리셋이 걷혔다").doesNotContain("quring_preset",
                    "quring_preset_revision");
            assertThat(liquibase(conn).listUnrunChangeSets(new Contexts(), new LabelExpression()))
                    .as("재적용 시 남는 changeset").isEmpty();
            assertThat(foreignKeys(conn)).as("이 체인은 FK 를 만들지 않는다").isEmpty();
        }
    }

    // 아래 둘은 메타데이터가 아니라 값을 써서 다시 읽는다 — 드라이버가 돌려주는 자릿수·형 이름은 DBMS 마다 다르다.
    @Test
    void theJoinTimeThatOrdersParticipantsKeepsMilliseconds() throws Exception {
        try (Connection conn = connect()) {
            liquibase(conn).update(new Contexts(), new LabelExpression());
            Timestamp written = Timestamp.valueOf("2026-01-02 03:04:05.678");
            try (PreparedStatement ps = conn.prepareStatement("INSERT INTO quring_session_member "
                    + "(session_id, member_id, kind, joined_at) VALUES ('probe', 'probe', 'person', ?)")) {
                ps.setTimestamp(1, written);
                ps.executeUpdate();
            }
            try {
                Timestamp read = readOne(conn, "SELECT joined_at FROM quring_session_member "
                        + "WHERE session_id = 'probe'", rs -> rs.getTimestamp(1));
                assertThat(read)
                        .as("참가자를 들어온 순서로 읽는 칸은 밀리초를 지닌다").isEqualTo(written);
            } finally {
                update(conn, "DELETE FROM quring_session_member WHERE session_id = 'probe'");
            }
        }
    }

    // explicit_defaults_for_timestamp 가 꺼진 MariaDB·MySQL 은 표의 첫 TIMESTAMP NOT NULL 열에 ON UPDATE CURRENT_TIMESTAMP 를 스스로
    // 붙인다 — 그 열을 말하지 않은 UPDATE 가 시각을 지금으로 바꾼다.
    @Test
    void aTimeNobodyWroteStaysWhenAnotherColumnChanges() throws Exception {
        try (Connection conn = connect()) {
            liquibase(conn).update(new Contexts(), new LabelExpression());

            assertThat(columnsTheServerRewrites(conn)).as("서버가 스스로 고치는 시각 열").isEmpty();

            Timestamp written = Timestamp.valueOf("2026-01-02 03:00:00");
            try (PreparedStatement ps = conn.prepareStatement("INSERT INTO quring_model_usage (orchestrator, model_nm,"
                    + " bucket_start, input_tokens, cached_input_tokens, output_tokens) VALUES ('probe', 'probe', ?, 1, 0, 0)")) {
                ps.setTimestamp(1, written);
                ps.executeUpdate();
            }
            try {
                update(conn, "UPDATE quring_model_usage SET input_tokens = 2 WHERE orchestrator = 'probe'");
                Timestamp read = readOne(conn, "SELECT bucket_start FROM quring_model_usage "
                        + "WHERE orchestrator = 'probe'", rs -> rs.getTimestamp(1));
                assertThat(read).as("토큰만 고친 줄의 시각").isEqualTo(written);
            } finally {
                update(conn, "DELETE FROM quring_model_usage WHERE orchestrator = 'probe'");
            }
        }
    }

    @Test
    void textAPersonWroteComesBackUnchanged() throws Exception {
        String text = "가나다 😀 Ünïcode";
        try (Connection conn = connect()) {
            liquibase(conn).update(new Contexts(), new LabelExpression());
            try (PreparedStatement ps = conn.prepareStatement("INSERT INTO quring_text_store "
                    + "(entity_type, entity_id, field_name, seq, content) VALUES ('probe', 'probe', 'body', 1, ?)")) {
                ps.setString(1, text);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = conn.prepareStatement("INSERT INTO quring_session_member "
                    + "(session_id, member_id, kind, display_name, joined_at) "
                    + "VALUES ('probe', 'probe', 'person', ?, CURRENT_TIMESTAMP)")) {
                ps.setString(1, text);
                ps.executeUpdate();
            }
            try {
                String piece = readOne(conn, "SELECT content FROM quring_text_store WHERE entity_type = 'probe'",
                        rs -> rs.getString(1));
                String name = readOne(conn, "SELECT display_name FROM quring_session_member "
                        + "WHERE session_id = 'probe'", rs -> rs.getString(1));
                assertThat(piece).as("긴 글 조각").isEqualTo(text);
                assertThat(name).as("참가자 이름").isEqualTo(text);
            } finally {
                update(conn, "DELETE FROM quring_text_store WHERE entity_type = 'probe'");
                update(conn, "DELETE FROM quring_session_member WHERE session_id = 'probe'");
            }
        }
    }

    private interface Cell<T> {
        T read(ResultSet rs) throws Exception;
    }

    private static <T> T readOne(Connection conn, String sql, Cell<T> cell) throws Exception {
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            assertThat(rs.next()).as(sql).isTrue();
            return cell.read(rs);
        }
    }

    private static void update(Connection conn, String sql) throws Exception {
        try (Statement st = conn.createStatement()) {
            st.executeUpdate(sql);
        }
    }

    private static Connection connect() throws Exception {
        return DriverManager.getConnection(System.getenv("DB_URL"), env("DB_USER", "testuser"),
                env("DB_PASS", "testpw"));
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isEmpty() ? fallback : value;
    }

    private static Liquibase liquibase(Connection conn) throws Exception {
        Database database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(conn));
        database.setDatabaseChangeLogTableName(TRACKING);
        database.setDatabaseChangeLogLockTableName(TRACKING_LOCK);
        return new Liquibase(CHANGELOG, new ClassLoaderResourceAccessor(), database);
    }

    // 식별자를 대소문자 접어 비교한다 — Oracle·H2 는 대문자로 돌려준다.
    private static List<String> tables(Connection conn) throws Exception {
        List<String> names = new ArrayList<>();
        try (ResultSet rs = conn.getMetaData().getTables(conn.getCatalog(), conn.getSchema(), "%",
                new String[] {"TABLE"})) {
            while (rs.next()) {
                names.add(rs.getString("TABLE_NAME").toLowerCase(Locale.ROOT));
            }
        }
        return names;
    }

    private static List<String> columnsTheServerRewrites(Connection conn) throws Exception {
        List<String> names = new ArrayList<>();
        if (!List.of("MySQL", "MariaDB").contains(conn.getMetaData().getDatabaseProductName())) {
            return names;
        }
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery("SELECT table_name, column_name"
                + " FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name LIKE 'quring%'"
                + " AND LOWER(extra) LIKE '%on update%' ORDER BY table_name")) {
            while (rs.next()) {
                names.add(rs.getString(1) + "." + rs.getString(2));
            }
        }
        return names;
    }

    private static List<String> foreignKeys(Connection conn) throws Exception {
        DatabaseMetaData meta = conn.getMetaData();
        List<String> names = new ArrayList<>();
        for (String table : tables(conn)) {
            for (String candidate : List.of(table, table.toUpperCase(Locale.ROOT))) {
                try (ResultSet rs = meta.getImportedKeys(conn.getCatalog(), conn.getSchema(), candidate)) {
                    while (rs.next()) {
                        names.add(rs.getString("FK_NAME"));
                    }
                }
            }
        }
        return names;
    }
}
