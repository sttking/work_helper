package com.daquv.quviagent.apps;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.contract.AppsApi.AppFolder;
import com.daquv.quviagent.group.GroupRows;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.permission.TestPermissions;

/**
 * incident — a report moved only when its owner signed in and a model walked an agent tool through it, so a deployment with no
 * model and owners who never sign in moved nothing. The operator's migration reads the report tables and moves every report
 * to its owner's app with what it had (the dashboard starred, sharing, folder, saved definitions, auto refresh), writing
 * each dataset's Data Endpoint as a row from its Saved SQL without running it. A dry run writes nothing; running again
 * changes nothing for a report already moved; a report that cannot move leaves nothing behind and does not stop the next.
 * Every report the run ends on keeps a result line with the reason: skipped when its owner has no usable account, failed when
 * its definition cannot be read or the move stops on an error.
 *
 * Rule: QAP-C11, QAP-C12, PID-A6
 */
@SpringBootTest
class ReportMigrationTest {

    private static final String PAGE = "{\"index.html\":\"<html><head></head><body><h1>%s</h1></body></html>\"}";

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ReportMigration migration;
    @Autowired
    private AppStore store;
    @Autowired
    private AppStars stars;
    @Autowired
    private AppMarks marks;
    @Autowired
    private AppShareTargets targets;

    @BeforeEach
    void clean() {
        for (String table : List.of("quring_report_move", "quring_app_report_version", "quring_trigger_fire",
                "quring_trigger", "quring_app_share_target", "quring_app_share_group", "quring_app_star", "quring_app_mark", "quring_app",
                "quring_app_bundle", "quvi_custom_report", "quvi_report_share_target", "quvi_dashboard_config",
                "quvi_report_auto_refresh", "quvi_sql_bookmark", "quvi_data_endpoint_share_target",
                "quvi_universe_source")) {
            jdbc.update("DELETE FROM " + table);
        }
        jdbc.update("DELETE FROM quring_text_store WHERE entity_type IN ('app_bundle', 'app_folders', 'trigger')");
        jdbc.update("DELETE FROM quvi_text_store WHERE entity_type IN ('CUSTOM_REPORT', 'CUSTOM_REPORT_VERSION',"
                + " 'REPORT_FOLDER', 'SQL_BOOKMARK', 'REPORT_MCP_QUERY', 'CUSTOM_REPORT_DATA')");
        TestPermissions.clear(jdbc);
        GroupRows.clear(jdbc);
        for (String id : List.of("ada", "bo", "op")) {
            TestPermissions.account(jdbc, id);
            GroupRows.reach(jdbc, id, 1L);
        }
        TestPermissions.role(jdbc, "op", "UNIVERSE_ADMIN");
        seed();
    }

    private void text(String type, String id, String field, String content) {
        jdbc.update("INSERT INTO quvi_text_store (entity_type, entity_id, field_name, seq, content) VALUES (?, ?, ?, 0, ?)",
                type, id, field, content);
    }

    private void savedSql(long id, String owner, Long source, String sql, String formatFields) {
        jdbc.update("INSERT INTO quvi_sql_bookmark (bookmark_id, user_id, universe_id, universe_source_id) VALUES (?, ?, 1, ?)",
                id, owner, source);
        text("SQL_BOOKMARK", String.valueOf(id), "sqlTemplate", sql);
        text("SQL_BOOKMARK", String.valueOf(id), "originalSql", sql);
        text("SQL_BOOKMARK", String.valueOf(id), "originalQuestion", "Question " + id);
        text("SQL_BOOKMARK", String.valueOf(id), "formatFields", formatFields);
    }

    private void report(long id, String owner, String title, long bookmark, String visibility) {
        jdbc.update("INSERT INTO quvi_custom_report (report_id, user_id, universe_id, title, visibility) VALUES (?, ?, 1, ?, ?)",
                id, owner, title, visibility);
        text("CUSTOM_REPORT", String.valueOf(id), "templateSource", String.format(PAGE, title));
        text("CUSTOM_REPORT", String.valueOf(id), "datasetsJson",
                "[{\"bookmarkId\":" + bookmark + ",\"userQuestion\":\"Dataset of " + title + "\"}]");
    }

    // 7 Weekly (ada, a saved definition) · 8 Overview (ada, dashboard, shared with bo, in a folder) · 9 Broken (ada, its
    // statement changes data) · 10 All hands (op, shared with the Universe, auto refresh) · 11 Fresh (bo, no Saved SQL source).
    private void seed() {
        savedSql(101, "ada", 5L, "SELECT m FROM sales WHERE m = '{{month}}'",
                "[{\"fieldName\":\"month\",\"type\":\"DATE\",\"originalValue\":\"2026-01\"},"
                        + "{\"fieldName\":\"today\",\"type\":\"SERVER_RELATIVE\",\"originalValue\":\"\"}]");
        savedSql(102, "ada", 5L, "SELECT item FROM items", "[]");
        savedSql(103, "ada", 5L, "DELETE FROM items", "[]");
        savedSql(104, "op", 5L, "WITH t AS (SELECT 1 AS n) SELECT n FROM t", "[]");
        savedSql(105, "bo", null, "SELECT 1", "[]");
        report(7, "ada", "Weekly", 101, null);
        report(8, "ada", "Overview", 102, "USERS");
        report(9, "ada", "Broken", 103, null);
        report(10, "op", "All hands", 104, "UNIVERSE");
        report(11, "bo", "Fresh", 105, null);
        jdbc.update("INSERT INTO quvi_report_share_target (report_id, user_id, sort_order) VALUES (8, 'bo', 0)");
        jdbc.update("INSERT INTO quvi_dashboard_config (config_id, user_id, universe_id, report_id) VALUES (1, 'ada', 1, 8)");
        text("REPORT_FOLDER", "ada", "body", "{\"folders\":[{\"id\":\"f1\",\"name\":\"Finance\"}],\"assign\":{\"8\":\"f1\"},"
                + "\"order\":[8]}");
        jdbc.update("INSERT INTO quvi_report_auto_refresh (report_id, enabled, interval_sec, cron) VALUES (10, TRUE, NULL,"
                + " '0 0 8 * * MON-FRI')");
        text("CUSTOM_REPORT_VERSION", "7", "log", "[{\"id\":1,\"at\":\"2026-03-01T10:00:00\",\"trigger\":\"SAVE\","
                + "\"byOwner\":true,\"title\":\"Weekly one\",\"bookmarkId\":101,\"bodies\":{\"datasetsJson\":\"h1\"},"
                + "\"files\":{\"index.html\":\"h2\"}}]");
        text("CUSTOM_REPORT_VERSION", "7:h1", "body", "[{\"bookmarkId\":101,\"userQuestion\":\"Dataset of Weekly\"}]");
        text("CUSTOM_REPORT_VERSION", "7:h2", "body", "<html><head></head><body><h1>One</h1></body></html>");
        // What reports 7 and 8 last showed their owner; report 10 was never run, so it stored nothing.
        storedRows(7, 2, "[{\"name\":\"m\",\"type\":\"VARCHAR\"}]");
        storedRows(8, 15000, null);
    }

    private void storedRows(long report, int rowCount, String columns) {
        text("CUSTOM_REPORT_DATA", String.valueOf(report), "ds:0:meta", "{\"rowCount\":" + rowCount + "}");
        if (columns != null) {
            text("CUSTOM_REPORT_DATA", String.valueOf(report), "ds:0:cols", columns);
        }
    }

    private String kept(String endpointTitle) {
        List<String> found = jdbc.queryForList("SELECT t.content FROM quvi_text_store t JOIN quvi_sql_bookmark b"
                + " ON t.entity_id = b.endpoint_id WHERE t.entity_type = 'REPORT_MCP_QUERY' AND t.field_name = 'snapshot'"
                + " AND b.title = ?", String.class, endpointTitle);
        return found.isEmpty() ? null : found.get(0);
    }

    private String declarations(String endpointTitle) {
        Long rowId = jdbc.queryForObject("SELECT bookmark_id FROM quvi_sql_bookmark WHERE endpoint_id IS NOT NULL"
                + " AND title = ?", Long.class, endpointTitle);
        return jdbc.queryForObject("SELECT content FROM quvi_text_store WHERE entity_type = 'SQL_BOOKMARK' AND entity_id = ?"
                + " AND field_name = 'formatFields'", String.class, String.valueOf(rowId));
    }

    private int endpointRows() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM quvi_sql_bookmark WHERE endpoint_id IS NOT NULL", Integer.class);
    }

    private void universeSource(long id, long universe) {
        universeSource(id, universe, "DB");
    }

    private void universeSource(long id, long universe, String kind) {
        jdbc.update("INSERT INTO quvi_universe_source (universe_source_id, universe_id, source_kind, source_id)"
                + " VALUES (?, ?, ?, ?)", id, universe, kind, id);
    }

    // 2026-12-28: reports whose statement cleans text with REPLACE(...) were refused as if they changed data.
    @Test
    void aReplaceFunctionReadsAndAReplaceStatementWrites() {
        assertThat(List.of(
                "SELECT REPLACE(name, '-', '') FROM items",
                "WITH t AS (SELECT replace (name, 'a', 'b') AS n FROM items) SELECT n FROM t",
                "SELECT Replace/* dashes */(name, '-', '') FROM items",
                "SELECT REPLACE\n(REPLACE(name, 'REPLACE INTO items', ''), ' ', '') FROM items"))
                .allMatch(QuviDataEndpoints::readsOnly);
        assertThat(List.of(
                "REPLACE INTO items VALUES (1)",
                "REPLACE items (id) VALUES (1)",
                "REPLACE(items)",
                "WITH t AS (SELECT 1 AS n) REPLACE INTO items SELECT n FROM t",
                "WITH t AS (SELECT 1 AS n) REPLACE items SELECT n FROM t",
                "WITH t AS (SELECT 1 AS n) REPLACE `items`(id) SELECT n FROM t",
                "WITH t AS (SELECT REPLACE(name, 'a', 'b') AS n FROM items) REPLACE items (id) SELECT n FROM t",
                "SELECT REPLACE(name, 'a', 'b') FROM items; REPLACE items VALUES (1)",
                "SELECT REPLACE(name, 'a', 'b') INTO copied FROM items",
                "CREATE OR REPLACE VIEW v AS SELECT 1"))
                .noneMatch(QuviDataEndpoints::readsOnly);
    }

    @Test
    void aSavedSqlThatNamesNoSourceTakesTheOnlyOneItsUniverseHas() {
        universeSource(31, 1);
        universeSource(32, 2);

        migration.run(false);

        assertThat(store.liveApp("report-11").orElseThrow().ownerUserId()).isEqualTo("bo");
        assertThat(jdbc.queryForObject("SELECT universe_source_id FROM quvi_sql_bookmark WHERE endpoint_id IS NOT NULL"
                + " AND user_id = 'bo'", Long.class)).isEqualTo(31L);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quvi_sql_bookmark WHERE bookmark_id = 105"
                + " AND universe_source_id IS NULL", Integer.class)).as("the Saved SQL itself is not changed").isEqualTo(1);
    }

    // A Universe may still hold the row of a retired file source, which is no DB Source.
    @Test
    void aFileSourceIsNotCountedAmongTheDbSourcesOfAUniverse() {
        universeSource(30, 1, "FILE");
        universeSource(31, 1);

        migration.run(false);

        assertThat(store.liveApp("report-11")).isPresent();
        assertThat(jdbc.queryForObject("SELECT universe_source_id FROM quvi_sql_bookmark WHERE endpoint_id IS NOT NULL"
                + " AND user_id = 'bo'", Long.class)).isEqualTo(31L);
    }

    @Test
    void aSavedSqlThatNamesNoSourceIsRefusedWhereItsUniverseHasOnlyAFileSource() {
        universeSource(30, 1, "FILE");

        migration.run(false);

        assertThat(store.liveApp("report-11")).isEmpty();
        assertThat(jdbc.queryForObject("SELECT reason FROM quring_report_move WHERE report_id = 11", String.class))
                .contains("names no DB Source and its Universe has 0");
    }

    @Test
    void aSavedSqlThatNamesNoSourceIsRefusedWhereItsUniverseHasSeveral() {
        universeSource(31, 1);
        universeSource(32, 1);

        migration.run(false);

        assertThat(store.liveApp("report-11")).isEmpty();
        assertThat(jdbc.queryForObject("SELECT reason FROM quring_report_move WHERE report_id = 11", String.class))
                .contains("names no DB Source and its Universe has 2");
    }

    // An older Saved SQL keeps its declarations only in the former column; one that has both is read from the newer place.
    @Test
    void anOlderSavedSqlMovesWithTheDeclarationsItsFormerColumnHolds() {
        String month = "{\"fieldName\":\"month\",\"type\":\"DATE\",\"originalValue\":\"2026-01\"}";
        jdbc.update("DELETE FROM quvi_text_store WHERE entity_type = 'SQL_BOOKMARK' AND entity_id = '101'"
                + " AND field_name = 'formatFields'");
        jdbc.update("UPDATE quvi_sql_bookmark SET format_fields_json = ? WHERE bookmark_id IN (101, 102)", "[" + month
                + ",{\"fieldName\":\"today\",\"type\":\"SERVER_RELATIVE\",\"originalValue\":\"\"}]");

        migration.run(false);

        assertThat(declarations("Question 101")).isEqualTo("[" + month + "]");
        assertThat(declarations("Question 102")).as("the newer place says it declares none").isEqualTo("[]");
    }

    @Test
    void aDryRunSaysWhatWouldMoveAndWritesNothing() {
        ReportMigration.Summary summary = migration.run(true);

        assertThat(summary).as("report 10 stored no rows, report 8 more than one result keeps")
                .isEqualTo(new ReportMigration.Summary(1, 2, 0, 0, 2));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_app", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_report_move", Integer.class)).isZero();
        assertThat(endpointRows()).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quvi_text_store WHERE field_name = 'snapshot'", Integer.class))
                .isZero();
        assertThat(stars.of(new PersonKey("ada"))).isEmpty();
    }

    @Test
    void everyReportMovesToItsOwnersAppWithWhatItHadAndNoSqlIsRun() {
        ReportMigration.Summary summary = migration.run(false);

        assertThat(summary.failed()).as("report 9 changes data, report 11's Saved SQL names no DB Source").isEqualTo(2);
        assertThat(store.liveApp("report-7").orElseThrow().ownerUserId()).isEqualTo("ada");
        assertThat(store.liveApp("report-10").orElseThrow().ownerUserId()).isEqualTo("op");
        assertThat(store.liveApp("report-9")).isEmpty();
        assertThat(store.liveApp("report-11")).isEmpty();

        // The dashboard is starred, the sharing and folder carried.
        assertThat(stars.of(new PersonKey("ada"))).contains("report-8");
        assertThat(store.liveApp("report-8").orElseThrow().visibility()).isEqualTo(AppVisibility.USERS);
        assertThat(targets.read("report-8")).containsExactly("bo");
        assertThat(store.liveApp("report-10").orElseThrow().visibility()).as("shared with the Universe becomes the Groups that reach it")
                .isEqualTo(AppVisibility.GROUPS);
        List<AppFolder> folders = marks.foldersOf(new PersonKey("ada"));
        assertThat(folders).singleElement().satisfies(f -> {
            assertThat(f.name()).isEqualTo("Finance");
            assertThat(f.appIds()).containsExactly("report-8");
        });

        // One Data Endpoint row per moved dataset, written from its Saved SQL as stored; nothing for the report that failed.
        assertThat(endpointRows()).isEqualTo(3);
        Map<String, Object> weekly = jdbc.queryForMap("SELECT bookmark_id, user_id, universe_source_id, source, title,"
                + " endpoint_id FROM quvi_sql_bookmark WHERE endpoint_id IS NOT NULL AND user_id = 'ada' AND title = 'Question 101'");
        assertThat(weekly.get("SOURCE")).isEqualTo("ENDPOINT");
        assertThat(((Number) weekly.get("UNIVERSE_SOURCE_ID")).longValue()).isEqualTo(5L);
        String rowId = String.valueOf(weekly.get("BOOKMARK_ID"));
        assertThat(jdbc.queryForObject("SELECT content FROM quvi_text_store WHERE entity_type = 'SQL_BOOKMARK' AND entity_id = ?"
                + " AND field_name = 'sqlTemplate'", String.class, rowId)).isEqualTo("SELECT m FROM sales WHERE m = '{{month}}'");
        assertThat(jdbc.queryForObject("SELECT content FROM quvi_text_store WHERE entity_type = 'SQL_BOOKMARK' AND entity_id = ?"
                + " AND field_name = 'formatFields'", String.class, rowId))
                .as("the server-computed date place is not a declaration")
                .isEqualTo("[{\"fieldName\":\"month\",\"type\":\"DATE\",\"originalValue\":\"2026-01\"}]");
        assertThat(jdbc.queryForObject("SELECT content FROM quvi_text_store WHERE entity_type = 'REPORT_MCP_QUERY'"
                + " AND entity_id = ? AND field_name = 'question'", String.class, weekly.get("ENDPOINT_ID")))
                .isEqualTo("Question 101");
        // The first value of a dataset is what its report last showed: the Data Endpoint's kept result points at the report's
        // stored rows, which quvi-data reads when the owner first opens the app. No rows are copied and none is run.
        assertThat(kept("Question 101")).isEqualTo("{\"seedFrom\":{\"reportId\":7,\"dataset\":0,\"columns\":[\"m\"]}}");
        assertThat(kept("Question 102")).isEqualTo("{\"seedFrom\":{\"reportId\":8,\"dataset\":0}}");
        assertThat(kept("Question 104")).as("report 10 stored no rows").isNull();
        assertThat(jdbc.queryForObject("SELECT left_out FROM quring_report_move WHERE report_id = 10", String.class))
                .contains("dataset_0: the report held no stored rows").contains("fresh");
        assertThat(jdbc.queryForObject("SELECT left_out FROM quring_report_move WHERE report_id = 8", String.class))
                .contains("dataset_0: the report stored 15000 rows").contains("first 10000");
        assertThat(jdbc.queryForList("SELECT left_out FROM quring_report_move WHERE report_id = 7", String.class))
                .as("report 7 carried its rows whole, so its line leaves nothing out").containsOnlyNulls();
        // The Data Endpoints of a shared report are opened to the same people.
        assertThat(jdbc.queryForObject("SELECT endpoint_visibility FROM quvi_sql_bookmark WHERE endpoint_id IS NOT NULL"
                + " AND title = 'Question 102'", String.class)).isEqualTo("USERS");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quvi_data_endpoint_share_target WHERE user_id = 'bo'",
                Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT endpoint_visibility FROM quvi_sql_bookmark WHERE endpoint_id IS NOT NULL"
                + " AND title = 'Question 104'", String.class)).isEqualTo("UNIVERSE");

        // The saved definition and the auto refresh came with it.
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_app_report_version WHERE app_id = 'report-7'",
                Integer.class)).as("the saved definition, then the current one").isEqualTo(2);
        assertThat(jdbc.queryForList("SELECT owner_id FROM quring_trigger", String.class)).containsExactly("op");

        // Every report has a result line; the ones not moved say why, and no report was changed.
        assertThat(jdbc.queryForObject("SELECT reason FROM quring_report_move WHERE report_id = 9", String.class))
                .contains("may change data");
        assertThat(jdbc.queryForObject("SELECT reason FROM quring_report_move WHERE report_id = 11", String.class))
                .contains("DB Source");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quvi_custom_report", Integer.class)).isEqualTo(5);
    }

    @Test
    void runningAgainChangesNothingForWhatMovedAndRetriesWhatDidNot() {
        migration.run(false);
        int endpoints = endpointRows();
        // The owner has opened the app since: the kept result is theirs now, and a second run leaves it as it is.
        jdbc.update("UPDATE quvi_text_store SET content = '{\"fingerprint\":\"f\",\"payload\":{}}' WHERE entity_type = 'REPORT_MCP_QUERY'"
                + " AND field_name = 'snapshot' AND entity_id IN (SELECT endpoint_id FROM quvi_sql_bookmark WHERE title = 'Question 101')");
        // After the move the owner took the app out of the Universe and unstarred nothing else: the owner's later choice stays.
        jdbc.update("DELETE FROM quring_app_share_target WHERE app_id = 'report-8'");

        ReportMigration.Summary again = migration.run(false);

        assertThat(again.already()).isEqualTo(3);
        assertThat(again.moved()).isZero();
        assertThat(again.failed()).isEqualTo(2);
        assertThat(endpointRows()).isEqualTo(endpoints);
        assertThat(kept("Question 101")).isEqualTo("{\"fingerprint\":\"f\",\"payload\":{}}");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_app", Integer.class)).isEqualTo(3);
        assertThat(targets.read("report-8")).as("not shared again over the owner's change").isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_trigger", Integer.class)).isEqualTo(1);
    }

    @Test
    void aReportWhoseOwnerHasNoUsableAccountIsSkippedWithALineAndMovesOnceTheAccountIsBack() {
        TestPermissions.clear(jdbc);
        for (String id : List.of("bo", "op")) {
            TestPermissions.account(jdbc, id);
        }

        assertThat(migration.run(true).skipped()).as("a dry run counts the same").isEqualTo(3);
        assertThat(lines()).isEmpty();

        ReportMigration.Summary summary = migration.run(false);

        assertThat(summary.skipped()).as("reports 7, 8 and 9 are ada's").isEqualTo(3);
        assertThat(summary.failed()).as("report 11's Saved SQL names no DB Source").isEqualTo(1);
        assertThat(lines()).contains("7 SKIPPED this account cannot make an app now",
                "8 SKIPPED this account cannot make an app now", "9 SKIPPED this account cannot make an app now");

        TestPermissions.account(jdbc, "ada");
        migration.run(false);

        assertThat(store.liveApp("report-7")).isPresent();
        assertThat(lines()).contains("7 CONVERTED null");
    }

    @Test
    void aReportWhoseDefinitionCannotBeReadKeepsAFailedLineAndAMovedOneKeepsItsOwn() {
        migration.run(false);
        jdbc.update("DELETE FROM quring_report_move WHERE report_id IN (9, 11)");

        ReportMigration.Summary summary = without("quvi_dashboard_config");

        assertThat(summary).isEqualTo(new ReportMigration.Summary(0, 0, 3, 0, 2));
        assertThat(lines()).containsExactly("7 CONVERTED null", "8 CONVERTED null",
                "9 FAILED the report's definition could not be read", "10 CONVERTED null",
                "11 FAILED the report's definition could not be read");
    }

    @Test
    void aMoveThatStopsOnAnErrorKeepsAFailedLine() {
        ReportMigration.Summary summary = without("quring_app");

        assertThat(summary.failed()).isEqualTo(5);
        assertThat(lines()).hasSize(5)
                .allSatisfy(line -> assertThat(line).endsWith("FAILED the move stopped on an error; nothing was kept"));
        assertThat(endpointRows()).isZero();
    }

    // 표의 이름을 바꿔 두면 그것을 읽는 자리가 예외로 멈춘다.
    private ReportMigration.Summary without(String table) {
        jdbc.execute("ALTER TABLE " + table + " RENAME TO " + table + "_away");
        try {
            return migration.run(false);
        } finally {
            jdbc.execute("ALTER TABLE " + table + "_away RENAME TO " + table);
        }
    }

    private List<String> lines() {
        return jdbc.query("SELECT report_id, outcome, reason FROM quring_report_move ORDER BY report_id",
                (rs, i) -> rs.getLong(1) + " " + rs.getString(2) + " " + rs.getString(3));
    }

    @Test
    void aStatementThatOnlyReadsIsKnownWithoutRunningIt() {
        assertThat(QuviDataEndpoints.readsOnly("SELECT a FROM t WHERE x = '{{p}}'")).isTrue();
        assertThat(QuviDataEndpoints.readsOnly("  -- note\n(WITH c AS (SELECT 1) SELECT * FROM c);")).isTrue();
        assertThat(QuviDataEndpoints.readsOnly("SELECT 'delete me' AS note FROM t")).isTrue();
        assertThat(QuviDataEndpoints.readsOnly("DELETE FROM t")).isFalse();
        assertThat(QuviDataEndpoints.readsOnly("SELECT 1; DROP TABLE t")).isFalse();
        assertThat(QuviDataEndpoints.readsOnly("WITH c AS (SELECT 1) INSERT INTO t SELECT * FROM c")).isFalse();
        assertThat(QuviDataEndpoints.readsOnly("SELECT * INTO copy FROM t")).isFalse();
    }
}
