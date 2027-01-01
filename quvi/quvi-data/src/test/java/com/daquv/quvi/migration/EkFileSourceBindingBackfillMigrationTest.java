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

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — 백필이 보고하는 건수는 실제로 세운 binding 수와 binding 없이 남긴 전역 파일 소스 수와
 * 같다. 전역 파일 소스는 binding 이 서기 전까지 무인 수집에 안 걸리므로, 배포 기록에 남는 이 건수가
 * 운영자가 수집이 멈춘 이유를 찾는 유일한 단서다.
 */
class EkFileSourceBindingBackfillMigrationTest {

    private Connection connection;

    @BeforeEach
    void setUp() throws Exception {
        connection = DriverManager.getConnection(
                "jdbc:h2:mem:file-source-binding-backfill;DB_CLOSE_DELAY=-1;MODE=PostgreSQL", "sa", "");
        try (Statement st = connection.createStatement()) {
            st.execute("CREATE SEQUENCE seq_quvi_universe_source START WITH 1 INCREMENT BY 50");
            st.execute("CREATE TABLE quvi_ek_file_source ("
                    + "id BIGINT PRIMARY KEY, name VARCHAR(255) NOT NULL, universe_id BIGINT)");
            st.execute("CREATE TABLE quvi_universe_source ("
                    + "universe_source_id BIGINT DEFAULT NEXT VALUE FOR seq_quvi_universe_source PRIMARY KEY,"
                    + " universe_id BIGINT NOT NULL, source_kind VARCHAR(16) NOT NULL,"
                    + " source_id BIGINT NOT NULL, alias VARCHAR(100) NOT NULL)");

            st.execute("INSERT INTO quvi_ek_file_source VALUES (1, 'Sales Files', 10)");
            st.execute("INSERT INTO quvi_ek_file_source VALUES (2, 'HR Files', 20)");
            st.execute("INSERT INTO quvi_ek_file_source VALUES (3, 'Shared A', NULL)");
            st.execute("INSERT INTO quvi_ek_file_source VALUES (4, 'Shared B', NULL)");
            // 이미 binding 을 가진 전역 소스는 binding 없이 남은 것으로 세지 않는다.
            st.execute("INSERT INTO quvi_ek_file_source VALUES (5, 'Shared C', NULL)");
            st.execute("INSERT INTO quvi_universe_source (universe_id, source_kind, source_id, alias)"
                    + " VALUES (10, 'FILE', 5, 'shared_c')");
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
    void reportsBindingsCreatedAndGlobalSourcesLeftUnbound() throws Exception {
        EkFileSourceBindingBackfillMigration migration = run();

        assertThat(count("SELECT COUNT(*) FROM quvi_universe_source")).isEqualTo(3);
        assertThat(migration.getConfirmationMessage()).contains("created=2", "globalUnbound=2");
    }

    @Test
    void rerun_createsNothingAndStillReportsTheUnboundGlobals() throws Exception {
        run();

        EkFileSourceBindingBackfillMigration second = run();

        assertThat(count("SELECT COUNT(*) FROM quvi_universe_source")).isEqualTo(3);
        assertThat(second.getConfirmationMessage()).contains("created=0", "globalUnbound=2");
    }

    private EkFileSourceBindingBackfillMigration run() throws Exception {
        H2Database database = new H2Database();
        database.setConnection(new JdbcConnection(connection));
        EkFileSourceBindingBackfillMigration migration = new EkFileSourceBindingBackfillMigration();
        migration.execute(database);
        return migration;
    }

    private int count(String sql) throws Exception {
        try (Statement st = connection.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getInt(1);
        }
    }
}
