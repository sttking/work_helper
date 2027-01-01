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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — units 를 지식 clip 로 내리는 백필의 <b>수량적 보증</b>: 옮긴 뒤 units 행 수가 옮기기
 * 전과 같고, 각 행의 {@code collation_checksum} 이 보존된다.
 *
 * <p>이 등식이 깨지면 층을 끼워 넣는 것만으로 지식 note 가 근거를 잃거나, 대조 기준이 초기화돼
 * 전 note 가 다음 정비 주기에 drift 로 재발화한다.
 *
 * <p>함께 잠그는 것: 백필은 <b>재실행해도 결과가 같다</b>(origin 당 clip 하나, units 중복 없음).
 *
 * <p>boundary — 실제 JDBC(H2)에 대고 마이그레이션 클래스를 그대로 돌린다. dialect 중립을 위해
 * id 를 시퀀스 DEFAULT 에 맡기는 구조라, 그 배관이 실제로 도는지는 SQL 을 태워야만 알 수 있다.
 */
class EkKnowledgeUnitBackfillMigrationTest {

    private Connection connection;

    @BeforeEach
    void setUp() throws Exception {
        connection = DriverManager.getConnection(
                "jdbc:h2:mem:ek-ku-backfill;DB_CLOSE_DELAY=-1;MODE=PostgreSQL", "sa", "");
        try (Statement st = connection.createStatement()) {
            st.execute("CREATE SEQUENCE seq_quvi_ek_knowledge_unit START WITH 1 INCREMENT BY 50");
            st.execute("CREATE SEQUENCE seq_quvi_ek_digest_knowledge_unit START WITH 1 INCREMENT BY 50");
            st.execute("CREATE TABLE quvi_ek_origin ("
                    + "origin_id BIGINT PRIMARY KEY, db_connection_id BIGINT, name VARCHAR(200))");
            st.execute("CREATE TABLE quvi_ek_digest_origin ("
                    + "id BIGINT PRIMARY KEY, digest_id BIGINT, origin_id BIGINT,"
                    + " collation_checksum VARCHAR(64))");
            st.execute("CREATE TABLE quvi_ek_knowledge_unit ("
                    + "knowledge_unit_id BIGINT DEFAULT NEXT VALUE FOR seq_quvi_ek_knowledge_unit PRIMARY KEY,"
                    + " db_connection_id BIGINT NOT NULL, origin_id BIGINT NOT NULL,"
                    + " name VARCHAR(255) NOT NULL, body_hash VARCHAR(64), origin_checksum VARCHAR(64),"
                    + " scope VARCHAR(4000), created_at TIMESTAMP NOT NULL, created_by VARCHAR(255))");
            st.execute("CREATE TABLE quvi_ek_digest_knowledge_unit ("
                    + "id BIGINT DEFAULT NEXT VALUE FOR seq_quvi_ek_digest_knowledge_unit PRIMARY KEY,"
                    + " digest_id BIGINT NOT NULL, knowledge_unit_id BIGINT NOT NULL,"
                    + " collation_checksum VARCHAR(64))");

            st.execute("INSERT INTO quvi_ek_origin VALUES (1, 100, 'guides/a.md')");
            st.execute("INSERT INTO quvi_ek_origin VALUES (2, 100, 'guides/b.md')");
            // 어느 note 에도 안 쓰이는 origin — clip 는 서되 units 행은 안 생긴다.
            st.execute("INSERT INTO quvi_ek_origin VALUES (3, 100, 'guides/unused.md')");
            st.execute("INSERT INTO quvi_ek_digest_origin VALUES (10, 7, 1, 'chk-a')");
            st.execute("INSERT INTO quvi_ek_digest_origin VALUES (11, 7, 2, 'chk-b')");
            // 같은 origin 이 다른 note 에도 쓰인다 (N:M).
            st.execute("INSERT INTO quvi_ek_digest_origin VALUES (12, 8, 1, 'chk-a2')");
        }
    }

    @AfterEach
    void tearDown() throws Exception {
        try (Statement st = connection.createStatement()) {
            st.execute("DROP ALL OBJECTS");
        }
        connection.close();
    }

    /** 옮긴 units 행 수와 각 행의 대조 기준이 그대로다 — origin 하나가 그대로 clip 하나가 된다. */
    @Test
    void movingOntoUnits_preservesRowCountAndCollationChecksum() throws Exception {
        Map<String, String> before = noteUnitByNoteAndOriginName();

        run();

        Map<String, String> after = noteUnitByNoteAndUnitName();
        assertThat(after).isEqualTo(before);
    }

    /** origin 마다 clip 하나가 서고 이름은 origin 이름을 그대로 쓴다 — 쓰이지 않는 origin 도 포함. */
    @Test
    void everyOrigin_getsOneBodylessUnitNamedAfterIt() throws Exception {
        run();

        List<String> rows = query(
                "SELECT o.name || '/' || u.name || '/' || COALESCE(u.body_hash, 'WHOLE') "
                        + "FROM quvi_ek_knowledge_unit u JOIN quvi_ek_origin o ON o.origin_id = u.origin_id "
                        + "ORDER BY u.origin_id");
        assertThat(rows).containsExactly(
                "guides/a.md/guides/a.md/WHOLE",
                "guides/b.md/guides/b.md/WHOLE",
                "guides/unused.md/guides/unused.md/WHOLE");
    }

    /** 재실행해도 같다 — clip 가 두 벌 생기거나 units 가 중복되지 않는다. */
    @Test
    void runningTwice_changesNothing() throws Exception {
        run();
        Map<String, String> afterFirst = noteUnitByNoteAndUnitName();
        long unitsAfterFirst = count("quvi_ek_knowledge_unit");

        run();

        assertThat(noteUnitByNoteAndUnitName()).isEqualTo(afterFirst);
        assertThat(count("quvi_ek_knowledge_unit")).isEqualTo(unitsAfterFirst);
    }

    private void run() throws Exception {
        H2Database database = new H2Database();
        database.setConnection(new JdbcConnection(connection));
        new EkKnowledgeUnitBackfillMigration().execute(database);
    }

    private Map<String, String> noteUnitByNoteAndOriginName() throws Exception {
        return pairs("SELECT m.digest_id || '/' || o.name, m.collation_checksum "
                + "FROM quvi_ek_digest_origin m JOIN quvi_ek_origin o ON o.origin_id = m.origin_id");
    }

    private Map<String, String> noteUnitByNoteAndUnitName() throws Exception {
        return pairs("SELECT m.digest_id || '/' || u.name, m.collation_checksum "
                + "FROM quvi_ek_digest_knowledge_unit m "
                + "JOIN quvi_ek_knowledge_unit u ON u.knowledge_unit_id = m.knowledge_unit_id");
    }

    private Map<String, String> pairs(String sql) throws Exception {
        Map<String, String> out = new LinkedHashMap<>();
        try (Statement st = connection.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) out.put(rs.getString(1), rs.getString(2));
        }
        return out;
    }

    private List<String> query(String sql) throws Exception {
        List<String> out = new ArrayList<>();
        try (Statement st = connection.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) out.add(rs.getString(1));
        }
        return out;
    }

    private long count(String table) throws Exception {
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM " + table)) {
            rs.next();
            return rs.getLong(1);
        }
    }
}
