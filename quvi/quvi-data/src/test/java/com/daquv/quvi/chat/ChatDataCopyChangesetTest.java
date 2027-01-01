package com.daquv.quvi.chat;

import com.daquv.quvi.fixture.LiquibaseApply;
import liquibase.Liquibase;
import liquibase.database.Database;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.lockservice.LockServiceFactory;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: boundary — 브라우저 계층이 자기 저장소에 들고 있던 대화·신고·선호가 정본으로 넘어오는
 *          한 번짜리 복사. 실행 기회가 배포당 한 번뿐이라 틀리면 프로덕션에서만 드러난다.
 *
 *          잠그는 것 넷: (1) 옛 표가 있으면 행이 <b>id 를 보존한 채</b> 넘어온다, (2) 같은
 *          changeset 을 다시 돌려도 늘지 않는다(델타 복사 겸 중복 방지), (3) 옛 표가 아예 없는
 *          신규 설치에서도 깨끗이 지나간다, (4) 죽은 종류의 본문 조각은 안 넘어온다, (5) 축 컬럼이
 *          붙기 전 형상도 세우지 않고 넘어온다.
 *
 *          master 전체가 아니라 이 version 파일만 적용한다 — 전체 적용은 20초짜리라 이 하나를
 *          확인하자고 치를 값이 아니다. 대신 옛 형상은 여기서 손으로 세운다.
 */
class ChatDataCopyChangesetTest {

    private static final String CHANGELOG = "db/changelog/v2.10.0/db.changelog-v2.10.0.xml";

    @Test
    void oldRowsArriveWithTheirIdsAndDoNotDuplicateOnRerun() throws Exception {
        try (Connection conn = freshDatabase("chat_copy_upgrade")) {
            createOldShape(conn);
            seedOldRows(conn);

            apply(conn);

            assertThat(rows(conn, "SELECT message_id FROM quvi_chat_message ORDER BY message_id"))
                    .as("발화는 id 를 보존한 채 넘어온다")
                    .containsExactly("41", "42");
            assertThat(rows(conn, "SELECT voc_id FROM quvi_chat_voc ORDER BY voc_id"))
                    .containsExactly("7");
            assertThat(rows(conn,
                    "SELECT setting_key FROM quvi_chat_user_setting ORDER BY setting_key"))
                    .containsExactly("main_view_mode");

            // 본문 조각 — 죽은 종류('SESSION')는 따라오지 않는다.
            assertThat(rows(conn, "SELECT entity_type || ':' || entity_id || ':' || seq "
                    + "FROM quvi_chat_text_store ORDER BY entity_type, entity_id, seq"))
                    .containsExactly("MESSAGE:41:0", "MESSAGE:41:1", "VOC:7:0");

            // 두 번째 적용 — Liquibase 원장을 비워 같은 changeset 을 다시 돌린다. 원장이 아니라
            // INSERT 안의 NOT EXISTS 가 중복을 막는다는 것이 이 단언의 요지다.
            exec(conn, "DELETE FROM databasechangelog");
            apply(conn);

            assertThat(count(conn, "quvi_chat_message")).isEqualTo(2);
            assertThat(count(conn, "quvi_chat_voc")).isEqualTo(1);
            assertThat(count(conn, "quvi_chat_user_setting")).isEqualTo(1);
            assertThat(count(conn, "quvi_chat_text_store")).isEqualTo(3);
        }
    }

    @Test
    void freshInstallPassesWithNothingToCopy() throws Exception {
        try (Connection conn = freshDatabase("chat_copy_fresh")) {
            apply(conn);

            assertThat(count(conn, "quvi_chat_message")).isZero();
            assertThat(count(conn, "quvi_chat_text_store")).isZero();
            assertThat(count(conn, "quvi_chat_user_setting")).isZero();
            assertThat(count(conn, "quvi_chat_voc")).isZero();
        }
    }

    @Test
    void aSchemaOlderThanTheRenameHaltsInsteadOfOrphaningData() throws Exception {
        try (Connection conn = freshDatabase("chat_copy_pre_rename")) {
            // 옛 이름의 표가 살아 있으면 그 배포는 브라우저 계층의 개명 이전이다. 새 이름을 찾는
            // 가드는 거짓이 되어 조용히 MARK_RAN 되고 데이터가 고아가 된다 — 그래서 세운다.
            exec(conn, "CREATE TABLE session_message (id BIGINT NOT NULL)");

            assertThatThrownBy(() -> apply(conn))
                    .as("개명 이전 형상에서는 기동이 멈춰야 한다")
                    .hasMessageContaining("session_message");
        }
    }

    @Test
    void aSchemaMissingTheAxisColumnGetsItsAxisBuiltFromTheUsersSetting() throws Exception {
        try (Connection conn = freshDatabase("chat_copy_pre_axis")) {
            createOldShape(conn);
            seedOldRows(conn);
            // 축 컬럼이 붙기 전 형상. 그 배포는 브라우저 계층으로 스스로 고칠 방법이 없으므로
            // 세우는 대신 축을 지어 넣는다 — 옛 값(5)과 다른 값을 심어 지어졌음을 구분한다.
            exec(conn, "ALTER TABLE chat_voc DROP COLUMN universe_id");
            exec(conn, "CREATE TABLE quvi_setting ("
                    + "user_id VARCHAR(255) NOT NULL, universe_id BIGINT)");
            exec(conn, "INSERT INTO quvi_setting VALUES ('u1', 9)");
            // 설정이 없는 사용자의 신고 — 축이 빈 채로 넘어온다(master 에게만 보인다).
            exec(conn, "INSERT INTO chat_voc "
                    + "(voc_id, user_id, workflow_id, session_id, registered_at, answered_at) "
                    + "VALUES (8, 'u-without-setting', 'wf-2', 'sess-2', "
                    + "TIMESTAMP '2026-08-02 10:00:00', NULL)");

            apply(conn);

            assertThat(rows(conn, "SELECT voc_id || ':' "
                    + "|| COALESCE(CAST(universe_id AS VARCHAR), '-') "
                    + "FROM quvi_chat_voc ORDER BY voc_id"))
                    .as("축은 신고자의 설정에서 지어진다 — 설정이 없으면 빈 채로 남는다")
                    .containsExactly("7:9", "8:-");
        }
    }

    // ===== helpers =====

    private static Connection freshDatabase(String name) throws Exception {
        return DriverManager.getConnection(
                "jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=-1;MODE=PostgreSQL", "sa", "");
    }

    /**
     * ⚠️ 적용 전에 락을 <b>강제 해제</b>한다. 이 헬퍼는 같은 커넥션에 두 번 불리는데(재실행 검증),
     * 호출마다 {@code Database} 를 새로 만들므로 Liquibase 의 락 장부가 호출 사이에 이어지지 않는다.
     * 앞 호출이 락 행을 남기면 뒤 호출은 그것을 살아 있는 홀더로 읽고 기본 대기시간(5분)을 통째로
     * 쓴 뒤 실패한다 — 죽은 행인데도 그렇다. 지울 수 있는 "남의 락" 은 없다: DB 는 메서드마다
     * 따로인 메모리 DB 이고 한 스레드만 쓴다.
     */
    private static void apply(Connection conn) throws Exception {
        Database database = DatabaseFactory.getInstance()
                .findCorrectDatabaseImplementation(new JdbcConnection(conn));
        // Liquibase.close() 가 이 커넥션까지 닫아버리므로 Database 를 닫지 않는다 — 호출자가 계속 쓴다.
        LiquibaseApply.serialized(() -> {
            LockServiceFactory.getInstance().getLockService(database).forceReleaseLock();
            new Liquibase(CHANGELOG, new ClassLoaderResourceAccessor(), database).update("");
        });
    }

    /** v1.0.8 시점의 브라우저 계층 형상. 죽은 컬럼은 세우지 않는다 — 복사가 참조하지 않는다. */
    private static void createOldShape(Connection conn) throws Exception {
        exec(conn, "CREATE TABLE chat_message ("
                + "message_id BIGINT NOT NULL, session_id VARCHAR(255) NOT NULL, "
                + "role VARCHAR(20) NOT NULL, created_at TIMESTAMP)");
        exec(conn, "CREATE TABLE chat_text_store ("
                + "entity_type VARCHAR(30) NOT NULL, entity_id VARCHAR(255) NOT NULL, "
                + "field_name VARCHAR(30) NOT NULL, seq INT NOT NULL, content VARCHAR(4000))");
        exec(conn, "CREATE TABLE chat_user_setting ("
                + "setting_id BIGINT NOT NULL, user_id VARCHAR(255) NOT NULL, "
                + "setting_key VARCHAR(100) NOT NULL, setting_value VARCHAR(255) NOT NULL, "
                + "updated_at TIMESTAMP)");
        exec(conn, "CREATE TABLE chat_voc ("
                + "voc_id BIGINT NOT NULL, user_id VARCHAR(100), universe_id BIGINT, "
                + "workflow_id VARCHAR(255), session_id VARCHAR(255), "
                + "registered_at TIMESTAMP NOT NULL, answered_at TIMESTAMP)");
    }

    private static void seedOldRows(Connection conn) throws Exception {
        exec(conn, "INSERT INTO chat_message VALUES "
                + "(41, 'sess-1', 'USER', TIMESTAMP '2026-08-01 10:00:00'), "
                // created_at 이 비어 있어도 넘어와야 한다 — 옛 표에서 nullable 이었다.
                + "(42, 'sess-1', 'AGENT', NULL)");
        exec(conn, "INSERT INTO chat_text_store VALUES "
                + "('MESSAGE', '41', 'message', 0, '{\"type\":'), "
                + "('MESSAGE', '41', 'message', 1, '\"user\"}'), "
                + "('VOC', '7', 'content', 0, '결과가 틀렸어요'), "
                + "('SESSION', '3', 'sessionQuestion', 0, '옛 session 질문')");
        exec(conn, "INSERT INTO chat_user_setting VALUES "
                + "(11, 'u1', 'main_view_mode', 'db', TIMESTAMP '2026-08-01 10:00:00')");
        exec(conn, "INSERT INTO chat_voc VALUES "
                + "(7, 'u1', 5, 'wf-1', 'sess-1', TIMESTAMP '2026-08-01 10:00:00', NULL)");
    }

    private static void exec(Connection conn, String sql) throws Exception {
        try (Statement st = conn.createStatement()) {
            st.execute(sql);
        }
    }

    private static long count(Connection conn, String table) throws Exception {
        return Long.parseLong(rows(conn, "SELECT COUNT(*) FROM " + table).get(0));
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
