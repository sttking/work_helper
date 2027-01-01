package com.daquv.quvi.migration;

import liquibase.database.core.H2Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.CustomChangeException;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: boundary — 옛 pipeline 의 node 행을 node config 행으로 옮기는 SQL 이 시퀀스 문법 없이 돈다. 시퀀스가 없는
 * DB 에서도 새 행의 id 는 이미 있는 행 뒤를 잇고, 이미 있는 (setting_id, node_type) 행은 건너뛰며, 다시 돌려도 결과가 같다.
 * 옛 표가 없으면 아무것도 하지 않지만, 표가 있는지 묻지 못하면 "없음" 으로 건너뛰지 않고 실패한다.
 */
class PipelineToNodeConfigMigrationTest {

    private Connection connection;

    @BeforeEach
    void setUp() throws Exception {
        connection = DriverManager.getConnection(
                "jdbc:h2:mem:pipeline-to-node-config;DB_CLOSE_DELAY=-1", "sa", "");
        try (Statement st = connection.createStatement()) {
            st.execute("CREATE TABLE quvi_setting (id INT PRIMARY KEY, nl2sql_pipeline_id INT,"
                    + " bot_pipeline_id INT, supervisor_pipeline_id INT, analytics_pipeline_id INT,"
                    + " utils_pipeline_id INT)");
            st.execute("CREATE TABLE quvi_pipeline_node (id INT PRIMARY KEY, pipeline_id INT, node_type VARCHAR(50),"
                    + " context_name VARCHAR(100), user_prompt_description VARCHAR(255),"
                    + " system_prompt_description VARCHAR(255), status VARCHAR(20))");
            st.execute("CREATE TABLE quvi_pipeline_node_tool (pipeline_node_id INT, tool_name VARCHAR(100))");
            st.execute("CREATE TABLE quvi_node_config (id BIGINT PRIMARY KEY, setting_id INT NOT NULL,"
                    + " node_type VARCHAR(50) NOT NULL, context_name VARCHAR(100),"
                    + " user_prompt_description VARCHAR(255), system_prompt_description VARCHAR(255),"
                    + " tool_names VARCHAR(4000), created_at TIMESTAMP, updated_at TIMESTAMP)");

            st.execute("INSERT INTO quvi_setting VALUES (1, 10, 20, NULL, NULL, NULL)");
            st.execute("INSERT INTO quvi_pipeline_node VALUES (100, 10, 'SQL_AGENT', 'sql', NULL, NULL, 'ACTIVE')");
            st.execute("INSERT INTO quvi_pipeline_node VALUES (101, 10, 'RESPONDENT', 'resp', NULL, NULL, NULL)");
            st.execute("INSERT INTO quvi_pipeline_node VALUES (102, 10, 'RETIRED', 'old', NULL, NULL, 'INACTIVE')");
            st.execute("INSERT INTO quvi_pipeline_node VALUES (200, 20, 'QUVI_BOT', 'bot', NULL, NULL, 'ACTIVE')");
            st.execute("INSERT INTO quvi_pipeline_node_tool VALUES (100, 'run_sql'), (100, 'describe_table')");
            // 이미 옮겨진 행 — 덮지 않고, 새 id 는 이 뒤를 잇는다.
            st.execute("INSERT INTO quvi_node_config (id, setting_id, node_type, context_name)"
                    + " VALUES (7, 1, 'RESPONDENT', 'kept')");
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
    void activeNodesBecomeNodeConfigRows_withIdsAfterTheExistingOnes() throws Exception {
        run();

        assertThat(rows()).containsExactly(
                "7/RESPONDENT/kept/null",
                "8/SQL_AGENT/sql/[\"describe_table\",\"run_sql\"]",
                "9/QUVI_BOT/bot/null");
    }

    @Test
    void runningTwice_changesNothing() throws Exception {
        run();
        List<String> afterFirst = rows();

        run();

        assertThat(rows()).isEqualTo(afterFirst);
    }

    @Test
    void noLegacyAgentTable_changesNothing() throws Exception {
        try (Statement st = connection.createStatement()) {
            st.execute("DROP TABLE quvi_pipeline_node");
        }

        run();

        assertThat(rows()).containsExactly("7/RESPONDENT/kept/null");
    }

    @Test
    void existenceCheckFailure_failsInsteadOfSkipping() throws Exception {
        Connection broken = DriverManager.getConnection(
                "jdbc:h2:mem:pipeline-to-node-config;DB_CLOSE_DELAY=-1", "sa", "");
        H2Database database = new H2Database();
        database.setConnection(new JdbcConnection(broken));
        broken.close();

        assertThatThrownBy(() -> new PipelineToNodeConfigMigration().execute(database))
                .isInstanceOf(CustomChangeException.class);
        assertThat(rows()).containsExactly("7/RESPONDENT/kept/null");
    }

    private void run() throws Exception {
        H2Database database = new H2Database();
        database.setConnection(new JdbcConnection(connection));
        new PipelineToNodeConfigMigration().execute(database);
    }

    private List<String> rows() throws Exception {
        List<String> out = new ArrayList<>();
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("SELECT id, node_type, context_name, tool_names"
                     + " FROM quvi_node_config ORDER BY id")) {
            while (rs.next()) {
                out.add(rs.getLong(1) + "/" + rs.getString(2) + "/" + rs.getString(3) + "/" + rs.getString(4));
            }
        }
        return out;
    }
}
