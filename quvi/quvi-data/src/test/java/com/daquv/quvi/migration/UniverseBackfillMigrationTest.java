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
 * Purpose: property — 백필의 <b>수량적 보증</b>: DbSource 하나당 Universe 하나, Universe 하나당 binding
 * 하나. 이 1:1 이 서 있어야 나중의 version anchor 이전이 설계 변경이 아니라 ID 재사상으로 줄어든다.
 *
 * <p>함께 잠그는 것: 백필은 <b>재실행해도 결과가 같다</b>.
 *
 * <p>boundary — 실제 JDBC(H2)에 대고 마이그레이션 클래스를 그대로 돌린다. id 를 시퀀스 DEFAULT 에
 * 맡기고 generated key 로 되받는 배관은 SQL 을 태워야만 도는지 알 수 있다.
 */
class UniverseBackfillMigrationTest {

    private Connection connection;

    @BeforeEach
    void setUp() throws Exception {
        connection = DriverManager.getConnection(
                "jdbc:h2:mem:universe-backfill;DB_CLOSE_DELAY=-1;MODE=PostgreSQL", "sa", "");
        try (Statement st = connection.createStatement()) {
            st.execute("CREATE SEQUENCE seq_quvi_universe START WITH 1 INCREMENT BY 50");
            st.execute("CREATE SEQUENCE seq_quvi_universe_source START WITH 1 INCREMENT BY 50");
            st.execute("CREATE TABLE quvi_db_connections ("
                    + "id BIGINT PRIMARY KEY, database_name VARCHAR(255), schema_name VARCHAR(255))");
            st.execute("CREATE TABLE quvi_universe ("
                    + "universe_id BIGINT DEFAULT NEXT VALUE FOR seq_quvi_universe PRIMARY KEY,"
                    + " name VARCHAR(255) NOT NULL, created_at TIMESTAMP NOT NULL)");
            st.execute("CREATE TABLE quvi_universe_source ("
                    + "universe_source_id BIGINT DEFAULT NEXT VALUE FOR seq_quvi_universe_source PRIMARY KEY,"
                    + " universe_id BIGINT NOT NULL, source_kind VARCHAR(16) NOT NULL,"
                    + " source_id BIGINT NOT NULL, alias VARCHAR(100) NOT NULL)");

            st.execute("INSERT INTO quvi_db_connections VALUES (1, 'Sales DB', 'public')");
            // database_name 이 비면 schema 로, 그것도 비면 id 로 떨어진다.
            st.execute("INSERT INTO quvi_db_connections VALUES (2, NULL, 'analytics')");
            st.execute("INSERT INTO quvi_db_connections VALUES (3, NULL, NULL)");
            // 숫자로 시작하는 이름 — 따옴표 없는 식별자로 못 쓰므로 alias 가 글자로 시작해야 한다.
            st.execute("INSERT INTO quvi_db_connections VALUES (4, '2024_sales', NULL)");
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
    void everyConnection_getsOneUniverseHoldingOnlyThatConnection() throws Exception {
        run();

        assertThat(count("quvi_universe")).isEqualTo(4);
        assertThat(count("quvi_universe_source")).isEqualTo(4);
        assertThat(query("SELECT us.source_kind || '/' || us.source_id "
                + "FROM quvi_universe_source us ORDER BY us.source_id"))
                .containsExactly("DB/1", "DB/2", "DB/3", "DB/4");
    }

    /** 이름은 접속 좌표에서 가장 구체적인 칸을, alias 는 그것을 식별자로 정규화한 값을 쓴다. */
    @Test
    void nameAndAlias_areDerivedFromTheConnectionCoordinate() throws Exception {
        run();

        assertThat(query("SELECT u.name || ' -> ' || us.alias "
                + "FROM quvi_universe u JOIN quvi_universe_source us ON us.universe_id = u.universe_id "
                + "ORDER BY us.source_id"))
                .containsExactly(
                        "Sales DB -> sales_db",
                        "analytics -> analytics",
                        "connection-3 -> connection_3",
                        "2024_sales -> s_2024_sales");
    }

    @Test
    void runningTwice_changesNothing() throws Exception {
        run();
        List<String> afterFirst = bindings();

        run();

        assertThat(bindings()).isEqualTo(afterFirst);
        assertThat(count("quvi_universe")).isEqualTo(4);
    }

    private void run() throws Exception {
        H2Database database = new H2Database();
        database.setConnection(new JdbcConnection(connection));
        new UniverseBackfillMigration().execute(database);
    }

    private List<String> bindings() throws Exception {
        return query("SELECT universe_id || '/' || source_kind || '/' || source_id || '/' || alias "
                + "FROM quvi_universe_source ORDER BY universe_source_id");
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
