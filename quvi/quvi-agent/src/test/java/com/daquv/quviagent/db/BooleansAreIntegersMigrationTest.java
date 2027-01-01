package com.daquv.quviagent.db;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.changelog.ChangeSet;

/**
 * incident — 2026-12-23: quring-agent did not start on MySQL, because its schema check refused the TINYINT a BOOLEAN column
 * becomes there. No table of the chain has a BOOLEAN column, and a database made before keeps every switch and call as it was:
 * on, off and, for an upload nobody has checked yet, unknown.
 */
class BooleansAreIntegersMigrationTest {

    private static final String CHANGELOG = "db/changelog-with-quvi.xml";

    @Test
    void valuesStayAsTheyWereAndNoBooleanColumnIsLeft() throws Exception {
        try (Connection conn = DriverManager.getConnection("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
             Statement st = conn.createStatement()) {
            Liquibase before = ChangelogSquashContract.liquibase(conn, CHANGELOG);
            List<String> ids = before.listUnrunChangeSets(new Contexts(), new LabelExpression()).stream()
                    .map(ChangeSet::getId).toList();
            int first = ids.indexOf(ids.stream().filter(id -> id.startsWith("v1.1.3-")).findFirst().orElseThrow());
            before.update(first, new Contexts(), new LabelExpression());
            st.executeUpdate("INSERT INTO quring_box_switch (box_name, enabled, updated_by, updated_at) VALUES"
                    + " ('off', FALSE, 'root', CURRENT_TIMESTAMP), ('on', TRUE, 'root', CURRENT_TIMESTAMP)");
            st.executeUpdate("INSERT INTO quring_person_box_switch (user_id, enabled, updated_by, updated_at) VALUES"
                    + " ('ada', FALSE, 'root', CURRENT_TIMESTAMP), ('bo', TRUE, 'root', CURRENT_TIMESTAMP)");
            st.executeUpdate("INSERT INTO quring_pc_call (call_id, session_id, user_id, server_name, call_kind, target, status,"
                    + " run_unasked, ship_remote_verified, created_at, expires_at) VALUES"
                    + " ('a', 's', 'ada', 'srv', 'k', 't', 'done', TRUE, TRUE, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),"
                    + " ('b', 's', 'ada', 'srv', 'k', 't', 'done', FALSE, FALSE, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),"
                    + " ('c', 's', 'ada', 'srv', 'k', 't', 'done', FALSE, NULL, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)");

            ChangelogSquashContract.apply(conn, CHANGELOG);

            assertThat(rows(st, "SELECT box_name, switched_on FROM quring_box_switch ORDER BY box_name"))
                    .containsExactly("off=0", "on=1");
            assertThat(rows(st, "SELECT user_id, switched_on FROM quring_person_box_switch ORDER BY user_id"))
                    .containsExactly("ada=0", "bo=1");
            assertThat(rows(st, "SELECT call_id, unasked FROM quring_pc_call ORDER BY call_id"))
                    .containsExactly("a=1", "b=0", "c=0");
            assertThat(rows(st, "SELECT call_id, ship_verified FROM quring_pc_call ORDER BY call_id"))
                    .as("an upload nobody has checked stays unknown").containsExactly("a=1", "b=0", "c=null");
            assertThat(rows(st, "SELECT table_name, column_name FROM information_schema.columns"
                    + " WHERE LOWER(table_name) LIKE 'quring%' AND LOWER(table_name) NOT LIKE 'quring_databasechangelog%'"
                    + " AND data_type = 'BOOLEAN'")).as("true and false are 1 and 0 in an INT column").isEmpty();
        }
    }

    private static List<String> rows(Statement st, String sql) throws Exception {
        List<String> out = new ArrayList<>();
        try (ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                out.add(rs.getString(1) + "=" + rs.getString(2));
            }
        }
        return out;
    }
}
