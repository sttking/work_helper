package com.daquv.quviagent.db;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.Database;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;

/**
 * invariant — a database that holds apps made under the old Universe-bound model moves to the person-bound one without
 * widening anyone's audience: an app shared to a whole Universe becomes shared to the live Groups that reach that Universe, or
 * stays personal when none does; a person keeps one star (the latest) and one mark per app (pinned if any was, opened latest);
 * the Universe columns and keys are gone and a second run changes nothing.
 */
class AppsWithoutUniverseMigrationTest {

    private static final String BEFORE = "db/squashed-with-quvi.xml";
    private static final String AFTER = "db/changelog-with-quvi.xml";
    private static final String TRACKING = "quring_databasechangelog";
    private static final String TRACKING_LOCK = "quring_databasechangeloglock";

    @Test
    void aDatabaseOfTheOldModelMovesWithoutWideningAnyAudience() throws Exception {
        try (Connection conn = DriverManager.getConnection("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
             Statement st = conn.createStatement()) {
            liquibase(conn, BEFORE).update(new Contexts(), new LabelExpression());
            oldRows(st);

            liquibase(conn, AFTER).update(new Contexts(), new LabelExpression());

            assertThat(columns(conn, "QURING_APP")).doesNotContain("OWNER_UNIVERSE_ID");
            assertThat(columns(conn, "QURING_APP_STAR")).doesNotContain("UNIVERSE_ID");
            assertThat(columns(conn, "QURING_APP_MARK")).doesNotContain("UNIVERSE_ID");
            assertThat(columns(conn, "QURING_REPORT_MOVE")).doesNotContain("UNIVERSE_ID");
            assertThat(columns(conn, "QURING_TRIGGER_MOVE")).as("a moved trigger still stands in a Universe")
                    .contains("UNIVERSE_ID");
            assertThat(primaryKey(conn, "QURING_APP_STAR")).containsExactly("USER_ID");
            assertThat(primaryKey(conn, "QURING_APP_MARK")).containsExactly("USER_ID", "APP_ID");

            // an app shared to a Universe: the live Groups that reach it, never a deleted one and never none-and-wide
            assertThat(visibility(st, "universe-one")).isEqualTo("GROUPS");
            assertThat(groupsOf(st, "universe-one")).containsExactly(1L, 3L);
            assertThat(visibility(st, "universe-two")).isEqualTo("GROUPS");
            assertThat(groupsOf(st, "universe-two")).containsExactly(3L);
            assertThat(visibility(st, "universe-lonely")).as("no Group reaches Universe 9").isEqualTo("PERSONAL");
            assertThat(groupsOf(st, "universe-lonely")).isEmpty();
            // everything else stays as it was
            assertThat(visibility(st, "picked")).isEqualTo("USERS");
            assertThat(strings(st, "SELECT user_id FROM quring_app_share_target WHERE app_id = 'picked'")).containsExactly("bo");
            assertThat(visibility(st, "mine")).isEqualTo("PERSONAL");
            assertThat(visibility(st, "org")).isNull();

            // one star per person: the latest, and on a tie the smaller app id
            assertThat(strings(st, "SELECT user_id || '=' || app_id FROM quring_app_star ORDER BY user_id"))
                    .containsExactly("ada=ledger", "bo=ledger", "cy=notes");

            // one mark per person and app: pinned if any was (the earliest pin), opened the latest
            assertThat(strings(st, "SELECT user_id || '/' || app_id || '/' || pinned || '/'"
                    + " || COALESCE(CAST(pinned_at AS VARCHAR(30)), 'null') || '/'"
                    + " || COALESCE(CAST(last_opened_at AS VARCHAR(30)), 'null') FROM quring_app_mark ORDER BY user_id, app_id"))
                    .containsExactly("ada/notes/1/2026-01-02 00:00:00/2026-01-05 00:00:00",
                            "ada/solo/0/null/2026-01-01 00:00:00",
                            "bo/notes/0/null/null");

            assertThat(liquibase(conn, AFTER).listUnrunChangeSets(new Contexts(), new LabelExpression())).isEmpty();
            // re-running every changeset of the new version changes nothing (the checks ask "done already?")
            try (Statement redo = conn.createStatement()) {
                redo.executeUpdate("DELETE FROM " + TRACKING + " WHERE id LIKE 'v1.0.1-%'");
            }
            liquibase(conn, AFTER).update(new Contexts(), new LabelExpression());
            assertThat(strings(st, "SELECT user_id || '=' || app_id FROM quring_app_star ORDER BY user_id"))
                    .containsExactly("ada=ledger", "bo=ledger", "cy=notes");
            assertThat(visibility(st, "universe-one")).isEqualTo("GROUPS");
        }
    }

    // Groups: 1 and 3 live, 2 deleted. Universe 1 is reached by 1, 2 and 3; Universe 2 by 3; Universe 9 by none.
    private static void oldRows(Statement st) throws Exception {
        for (long g : new long[] {1, 2, 3}) {
            st.executeUpdate("INSERT INTO quring_group (group_id, group_nm, source_cd, created_by, created_at, updated_by,"
                    + " updated_at, deleted_at) VALUES (" + g + ", 'G" + g + "', 'QURING', 't', CURRENT_TIMESTAMP, 't',"
                    + " CURRENT_TIMESTAMP, " + (g == 2 ? "CURRENT_TIMESTAMP" : "NULL") + ")");
        }
        st.executeUpdate("INSERT INTO quring_group_universe (group_id, universe_id) VALUES (1, 1), (2, 1), (3, 1), (3, 2)");
        app(st, "universe-one", "ada", 1, "UNIVERSE");
        app(st, "universe-two", "ada", 2, "UNIVERSE");
        app(st, "universe-lonely", "ada", 9, "UNIVERSE");
        app(st, "picked", "ada", 1, "USERS");
        app(st, "mine", "ada", 1, "PERSONAL");
        st.executeUpdate("INSERT INTO quring_app (app_id, name, owned_by, install_path, bundle_hash, created_at, updated_at)"
                + " VALUES ('org', 'Org', 'deployment', 'directory', 'h', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)");
        st.executeUpdate("INSERT INTO quring_app_share_target (app_id, user_id, sort_order) VALUES ('picked', 'bo', 0)");
        st.executeUpdate("INSERT INTO quring_report_move (move_id, report_id, owner_id, universe_id, outcome, moved_at)"
                + " VALUES (1, 7, 'ada', 1, 'CONVERTED', CURRENT_TIMESTAMP)");

        star(st, "ada", 1, "notes", "2026-01-01 00:00:00");
        star(st, "ada", 2, "ledger", "2026-01-03 00:00:00");
        star(st, "bo", 1, "ledger", "2026-01-01 00:00:00");
        star(st, "bo", 2, "notes", "2026-01-01 00:00:00");
        star(st, "cy", 1, "notes", "2026-01-01 00:00:00");

        mark(st, "ada", 1, "notes", 0, null, "2026-01-05 00:00:00");
        mark(st, "ada", 2, "notes", 1, "2026-01-02 00:00:00", "2026-01-03 00:00:00");
        mark(st, "ada", 3, "notes", 1, "2026-01-04 00:00:00", null);
        mark(st, "ada", 1, "solo", 0, null, "2026-01-01 00:00:00");
        mark(st, "bo", 1, "notes", 0, null, null);
    }

    private static void app(Statement st, String id, String owner, long universe, String visibility) throws Exception {
        st.executeUpdate("INSERT INTO quring_app (app_id, name, owned_by, install_path, bundle_hash, created_at, updated_at,"
                + " owner_user_id, owner_universe_id, visibility) VALUES ('" + id + "', '" + id + "', 'person', 'api', 'h',"
                + " CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, '" + owner + "', " + universe + ", '" + visibility + "')");
    }

    private static void star(Statement st, String user, long universe, String app, String at) throws Exception {
        st.executeUpdate("INSERT INTO quring_app_star (user_id, universe_id, app_id, starred_at) VALUES ('" + user + "', "
                + universe + ", '" + app + "', TIMESTAMP '" + at + "')");
    }

    private static void mark(Statement st, String user, long universe, String app, int pinned, String pinnedAt, String openedAt)
            throws Exception {
        st.executeUpdate("INSERT INTO quring_app_mark (user_id, universe_id, app_id, pinned, pinned_at, last_opened_at)"
                + " VALUES ('" + user + "', " + universe + ", '" + app + "', " + pinned + ", "
                + (pinnedAt == null ? "NULL" : "TIMESTAMP '" + pinnedAt + "'") + ", "
                + (openedAt == null ? "NULL" : "TIMESTAMP '" + openedAt + "'") + ")");
    }

    private static String visibility(Statement st, String app) throws Exception {
        List<String> found = strings(st, "SELECT COALESCE(visibility, 'null') FROM quring_app WHERE app_id = '" + app + "'");
        return found.get(0).equals("null") ? null : found.get(0);
    }

    private static List<Long> groupsOf(Statement st, String app) throws Exception {
        return strings(st, "SELECT CAST(group_id AS VARCHAR(20)) FROM quring_app_share_group WHERE app_id = '" + app
                + "' ORDER BY sort_order").stream().map(Long::valueOf).toList();
    }

    private static List<String> strings(Statement st, String sql) throws Exception {
        List<String> out = new ArrayList<>();
        try (ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                out.add(rs.getString(1));
            }
        }
        return out;
    }

    private static Set<String> columns(Connection conn, String table) throws Exception {
        Set<String> names = new TreeSet<>();
        try (ResultSet rs = conn.getMetaData().getColumns(null, "PUBLIC", table, "%")) {
            while (rs.next()) {
                names.add(rs.getString("COLUMN_NAME"));
            }
        }
        return names;
    }

    private static List<String> primaryKey(Connection conn, String table) throws Exception {
        java.util.Map<Integer, String> keys = new java.util.TreeMap<>();
        try (ResultSet rs = conn.getMetaData().getPrimaryKeys(null, "PUBLIC", table)) {
            while (rs.next()) {
                keys.put((int) rs.getShort("KEY_SEQ"), rs.getString("COLUMN_NAME"));
            }
        }
        return List.copyOf(keys.values());
    }

    private static Liquibase liquibase(Connection conn, String changelog) throws Exception {
        Database database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(conn));
        database.setDatabaseChangeLogTableName(TRACKING);
        database.setDatabaseChangeLogLockTableName(TRACKING_LOCK);
        return new Liquibase(changelog, new ClassLoaderResourceAccessor(), database);
    }
}
