package com.daquv.quviagent.apps;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.group.GroupRows;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * invariant — a report becomes its owner's app whole or leaves nothing: on success one PERSONAL app of the owner holds
 * the report's view files and a map from each dataset to a Data Endpoint the owner made from that dataset's Saved SQL; when a
 * dataset cannot become a Data Endpoint, or an error stops the conversion of the saved definitions, the ones already made are
 * deleted, one that could not be deleted is named on the line, and no app is left; a report that would pass the
 * owner's Data Endpoint cap is skipped before anything is made; every outcome is recorded, and a
 * moved report maps to its one app. A dataset read from a Saved SQL is made from that Saved SQL by its id, so the new
 * Data Endpoint runs on the DB Source the Saved SQL was saved on. The manifest declares the general tools the report's Share
 * makes its files with, and CallDataEndpoint only when the app reads or writes through a Data Endpoint. The report's saved
 * definitions (Report Version) become the app's, each converted as the current one is and reading the current Data Endpoints
 * — no Data Endpoint is made for an old one — with who saved each kept, and the line says which read other datasets than now.
 * A dataset whose report stored rows has its Data Endpoint marked to start from them (the rows are not moved); one that has
 * none, or whose rows cannot be carried, is named on the line as read fresh at first, above the rows one result keeps it says
 * so, and none of this fails the move.
 *
 * Rule: QAP-C11, QAP-C12, QAP-C19
 */
@SpringBootTest
class ReportConversionsTest {

    private static final long REPORT = 7L;

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ReportConversions conversions;
    @Autowired
    private AppStore store;
    @Autowired
    private AppManifests manifests;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM quring_report_move");
        jdbc.update("DELETE FROM quring_app_report_version");
        jdbc.update("DELETE FROM quring_app_share_target");
        jdbc.update("DELETE FROM quring_app_share_group");
        jdbc.update("DELETE FROM quring_app");
        jdbc.update("DELETE FROM quring_text_store WHERE entity_type = 'app_bundle'");
        jdbc.update("DELETE FROM quring_app_bundle");
        TestPermissions.clear(jdbc);
        GroupRows.clear(jdbc);
        for (String id : List.of("ada", "bo")) {
            TestPermissions.account(jdbc, id);
            GroupRows.reach(jdbc, id, 1L);
        }
    }

    /** Data Endpoint 행 대신 — 만든 endpoint 를 기억하고, 정해 둔 질문의 dataset 은 만들기를 거절한다. */
    private static final class Surface implements ReportConversions.Definitions, ReportConversions.Endpoints {
        final JsonNode report;
        final Set<String> failing = new HashSet<>();
        final List<Map<String, Object>> created = new ArrayList<>();
        final Set<String> live = new LinkedHashSet<>();
        final List<String> deleted = new ArrayList<>();
        final Map<Long, JsonNode> versions = new LinkedHashMap<>();
        // 보고서의 저장된 행 — 비어 있으면 이 정의는 그것을 말하지 않는다(null).
        final Map<Integer, ReportConversions.StoredRows> stored = new LinkedHashMap<>();
        final List<String> carried = new ArrayList<>();
        boolean carryFails;
        boolean versionsBreak;
        final Set<String> undeletable = new HashSet<>();
        Runnable beforeDelete = () -> { };

        Surface(JsonNode report) {
            this.report = report;
        }

        @Override
        public JsonNode version(long reportId, long versionId) {
            if (versionsBreak) {
                throw new DataAccessResourceFailureException("connection lost");
            }
            return versions.get(versionId);
        }

        @Override
        public ReportConversions.StoredRows storedRows(long reportId, int datasetIndex) {
            return stored.isEmpty() ? null : stored.getOrDefault(datasetIndex, new ReportConversions.StoredRows(0, null));
        }

        @Override
        public boolean carryStoredRows(String endpointId, long reportId, int datasetIndex,
                                       ReportConversions.StoredRows rows) {
            if (carryFails) {
                return false;
            }
            carried.add(endpointId + "<-" + reportId + ":" + datasetIndex);
            return true;
        }

        @Override
        public String create(String owner, ReportBundles.Dataset dataset) {
            Map<String, Object> arguments = dataset.createArguments();
            if (failing.contains((String) arguments.get("question"))) {
                throw new ReportConversions.Refused("its statement may change data");
            }
            String id = "ep" + (created.size() + 1);
            created.add(arguments);
            live.add(id);
            return id;
        }

        @Override
        public void share(String endpointId, String visibility, List<String> users) {
        }

        @Override
        public List<String> delete(java.util.Collection<String> endpointIds) {
            beforeDelete.run();
            List<String> left = endpointIds.stream().filter(undeletable::contains).toList();
            endpointIds.stream().filter(id -> !left.contains(id)).forEach(id -> {
                live.remove(id);
                deleted.add(id);
            });
            return left;
        }
    }

    private ReportConversions.Result convertOf(String owner, Surface surface) {
        return convertOf(owner, REPORT, null, surface);
    }

    private ReportConversions.Result convertOf(String owner, long reportId, String address, Surface surface) {
        return conversions.convert(owner, reportId, address, surface.report, surface, surface, false);
    }

    private static JsonNode report() {
        Map<String, String> vfs = new LinkedHashMap<>();
        vfs.put("index.html", "<html><head><title>S</title></head><body><div id=\"c\" onclick=\"show()\"></div>"
                + "<script>fetch('/api/datasets/dataset_0')</script></body></html>");
        vfs.put("styles.css", "body{margin:0}");
        vfs.put("ui/chart.js", "draw();");
        vfs.put("data/load.js", "load();");
        ArrayNode datasets = JsonMappers.DEFAULT.createArrayNode();
        datasets.addObject().put("bookmarkId", "__BM_0__").put("userQuestion", "Sales by month");
        datasets.addNull();
        datasets.addObject().put("bookmarkId", "__BM_1__").put("userQuestion", "Top items");

        ObjectNode data = JsonMappers.DEFAULT.createObjectNode();
        ObjectNode bundle = data.putObject("bundle");
        ObjectNode report = bundle.putObject("report");
        report.put("title", "Monthly sales").put("bookmarkPlaceholder", "__BM_0__");
        ObjectNode text = report.putObject("textFields");
        text.put("templateSource", JsonMappers.DEFAULT.valueToTree(vfs).toString());
        text.put("datasetsJson", datasets.toString());
        ArrayNode bookmarks = bundle.putArray("bookmarks");
        bookmarks.addObject().put("placeholder", "__BM_0__").put("originalQuestion", "Sales by month")
                .put("formatFieldsJson", "[{\"fieldName\":\"month\",\"type\":\"DATE\",\"originalValue\":\"2026-01\"},"
                        + "{\"fieldName\":\"today\",\"type\":\"SERVER_RELATIVE\",\"originalValue\":\"\"}]")
                .put("sqlTemplate", "SELECT m, amt FROM sales WHERE m = '{{month}}'")
                .put("originalSql", "SELECT m, amt FROM sales WHERE m = '2026-01'");
        bookmarks.addObject().put("placeholder", "__BM_1__").put("originalQuestion", "Top items")
                .put("formatFieldsJson", "[]").putNull("sqlTemplate").put("originalSql", "SELECT item FROM items");
        data.putNull("shareScope");
        return data;
    }

    // 첫 값은 보고서가 마지막으로 보여 주던 소유자의 행이다(#11057). 나르지 못한 dataset 은 결과 줄에 남고 옮김은 이어진다.
    @Test
    void aDatasetWhoseReportStoredRowsStartsFromThemAndTheOthersAreSaidToStartFresh() {
        Surface surface = new Surface(report());
        surface.stored.put(0, new ReportConversions.StoredRows(12, List.of("m", "amt")));

        ReportConversions.Result result = convertOf("ada", surface);

        assertThat(result.outcome()).isEqualTo(ReportConversions.Outcome.CONVERTED);
        assertThat(surface.carried).containsExactly("ep1<-7:0");
        assertThat(result.leftOut()).singleElement().satisfies(line -> assertThat(line)
                .startsWith("dataset_2: the report held no stored rows").contains("fresh"));
        assertThat(result.partly()).isTrue();
    }

    @Test
    void aDatasetWithMoreStoredRowsThanOneResultKeepsIsCarriedAsFarAsTheCapAndTheLineSaysSo() {
        Surface surface = new Surface(report());
        surface.stored.put(0, new ReportConversions.StoredRows(10_001, null));
        surface.stored.put(2, new ReportConversions.StoredRows(10_000, null));

        ReportConversions.Result result = convertOf("ada", surface);

        assertThat(surface.carried).containsExactly("ep1<-7:0", "ep2<-7:2");
        assertThat(result.leftOut()).singleElement().satisfies(line -> assertThat(line)
                .startsWith("dataset_0: the report stored 10001 rows").contains("first 10000"));
    }

    @Test
    void storedRowsThatCannotBeCarriedNeverFailTheMoveAndTheLineSaysTheFirstValueIsFresh() {
        Surface surface = new Surface(report());
        surface.stored.put(0, new ReportConversions.StoredRows(3, null));
        surface.stored.put(2, new ReportConversions.StoredRows(3, null));
        surface.carryFails = true;

        ReportConversions.Result result = convertOf("ada", surface);

        assertThat(result.outcome()).isEqualTo(ReportConversions.Outcome.CONVERTED);
        assertThat(store.liveApp("report-7")).isPresent();
        assertThat(surface.live).containsExactly("ep1", "ep2");
        assertThat(result.leftOut()).hasSize(2).allSatisfy(line -> assertThat(line).contains("could not be carried"));
    }

    @Test
    void aMoveThatFailsAfterAMarkTakesTheMarkedDataEndpointBackWithTheRest() {
        Surface surface = new Surface(report());
        surface.stored.put(0, new ReportConversions.StoredRows(3, null));
        surface.failing.add("Top items");

        ReportConversions.Result result = convertOf("ada", surface);

        assertThat(result.outcome()).isEqualTo(ReportConversions.Outcome.FAILED);
        assertThat(surface.carried).containsExactly("ep1<-7:0");
        assertThat(surface.live).as("the endpoint carrying the mark is deleted with it").isEmpty();
        assertThat(store.liveApp("report-7")).isEmpty();
    }

    @Test
    void aDryRunSaysWhichStoredRowsWouldBeCarriedAndCarriesNone() {
        Surface surface = new Surface(report());
        surface.stored.put(0, new ReportConversions.StoredRows(3, null));

        ReportConversions.Result result = conversions.convert("ada", REPORT, null, surface.report, surface, surface, true);

        assertThat(surface.carried).isEmpty();
        assertThat(result.leftOut()).singleElement().satisfies(line -> assertThat(line).startsWith("dataset_2:"));
    }

    @Test
    void aDatasetFromASavedSqlIsMadeFromThatSavedSqlSoItKeepsItsDbSource() {
        ObjectNode data = (ObjectNode) report();
        data.putObject("savedSqlIds").put("__BM_0__", 41).put("__BM_1__", 42);
        Surface surface = new Surface(data);

        ReportConversions.Result result = conversions.convert("ada", REPORT, null, surface.report, surface, surface, false);

        assertThat(result.outcome()).isEqualTo(ReportConversions.Outcome.CONVERTED);
        // 문장·선언을 건네지 않는다 — quvi-data 가 그 Saved SQL 의 기록(저장된 DB Source 포함)에서 읽는다.
        assertThat(surface.created).hasSize(2);
        assertThat(surface.created.get(0)).containsEntry("savedSqlId", 41L).containsEntry("question", "Sales by month")
                .doesNotContainKeys("sql", "parameters");
        assertThat(surface.created.get(1)).containsEntry("savedSqlId", 42L).doesNotContainKeys("sql", "parameters");
    }

    @Test
    void aReportBecomesOnePersonalAppOfItsOwnerReadingDataEndpointsTheOwnerMade() {
        Surface surface = new Surface(report());

        ReportConversions.Result result = conversions.convert("ada", REPORT, null, surface.report, surface, surface, false);

        assertThat(result.outcome()).isEqualTo(ReportConversions.Outcome.CONVERTED);
        assertThat(result.appId()).isEqualTo("report-7");
        assertThat(result.partly()).isFalse();
        AppStore.View app = store.liveApp("report-7").orElseThrow();
        assertThat(app.ownerUserId()).isEqualTo("ada");
        assertThat(app.visibility()).isEqualTo(AppVisibility.PERSONAL);
        assertThat(app.name()).isEqualTo("Monthly sales");
        assertThat(manifests.of(app.bundleHash()).orElseThrow().tools()).isEqualTo(Map.of("quvi-data",
                List.of("CallDataEndpoint", "ReadDataEndpoint", "PlanReportPptx", "ExportReportPptx", "ExportReportHtml")));
        // 호스트가 CallDataEndpoint 에서 지키는 문 — 만든 Data Endpoint 둘이다.
        assertThat(manifests.of(app.bundleHash()).orElseThrow().dataEndpoints()).containsExactly("ep1", "ep2");

        // dataset 마다 그 Saved SQL 의 문장과 선언 — 서버가 매번 계산하는 항목은 선언이 아니다.
        assertThat(surface.created).hasSize(2);
        assertThat(surface.created.get(0).get("sql")).isEqualTo("SELECT m, amt FROM sales WHERE m = '{{month}}'");
        assertThat(surface.created.get(0).get("question")).isEqualTo("Sales by month");
        assertThat(surface.created.get(0).get("parameters").toString())
                .isEqualTo("[{\"name\":\"month\",\"type\":\"DATE\",\"default\":\"2026-01\"}]");
        assertThat(surface.created.get(1).get("sql")).isEqualTo("SELECT item FROM items");
        assertThat(surface.created.get(1)).doesNotContainKey("parameters");

        Map<String, String> files = store.bundleFiles(app.bundleHash()).orElseThrow();
        assertThat(files.get("report-datasets.js")).contains("{\"reportId\":7,\"title\":\"Monthly sales\","
                + "\"datasets\":{\"dataset_0\":\"ep1\",\"dataset_2\":\"ep2\"},");
        assertThat(files).containsKeys("report-document.js", "_kit/report-actions.js", "_kit/report-layout.js");
        assertThat(files).containsKeys("_kit/report-compat.js", "_kit/report-kit.js", "_kit/vendor/chart.umd.min.js");
        String index = files.get("index.html");
        assertThat(index).doesNotContain("onclick").doesNotContain("<script>");
        assertThat(index.indexOf("report-datasets.js")).isLessThan(index.indexOf("styles.css"));
        assertThat(index.indexOf("report-inline-1.js")).isLessThan(index.indexOf("report-handlers.js"));
        assertThat(index.indexOf("data/load.js")).isLessThan(index.indexOf("ui/chart.js"));
        assertThat(files.get("report-inline-1.js")).isEqualTo("fetch('/api/datasets/dataset_0')");
        assertThat(files.get("report-handlers.js")).contains("show()");
        assertThat(files).containsKeys("styles.css", "ui/chart.js", "data/load.js", "manifest.json");

        assertThat(conversions.appOf(REPORT)).contains("report-7");
        assertThat(conversions.of("ada")).singleElement()
                .satisfies(r -> assertThat(r.outcome()).isEqualTo(ReportConversions.Outcome.CONVERTED));
    }

    @Test
    void aReportThatReadsNoDataStillDeclaresItsFileToolsButNotCallDataEndpoint() {
        ObjectNode data = (ObjectNode) report();
        ObjectNode report = (ObjectNode) data.path("bundle").path("report");
        report.remove("bookmarkPlaceholder");
        ObjectNode text = (ObjectNode) report.path("textFields");
        text.put("datasetsJson", "[]");
        text.put("templateSource", "{\"index.html\":\"<html><body><h1>Notes</h1></body></html>\"}");

        ReportConversions.Result result = convertOf("ada", new Surface(data));

        assertThat(result.outcome()).isEqualTo(ReportConversions.Outcome.CONVERTED);
        AppStore.View app = store.liveApp("report-7").orElseThrow();
        assertThat(manifests.of(app.bundleHash()).orElseThrow().tools())
                .isEqualTo(Map.of("quvi-data", List.of("PlanReportPptx", "ExportReportPptx", "ExportReportHtml")));
        assertThat(manifests.of(app.bundleHash()).orElseThrow().dataEndpoints()).isEmpty();
    }

    // A `quvi.write(` in the document with no embedded Data Endpoint leaves the layer nothing to call — declaring
    // CallDataEndpoint with no ids would let the host pass any id.
    @Test
    void aDocumentThatWritesWithNoEmbeddedDataEndpointDeclaresNoCallDataEndpoint() {
        ObjectNode data = (ObjectNode) report();
        ObjectNode report = (ObjectNode) data.path("bundle").path("report");
        report.remove("bookmarkPlaceholder");
        ObjectNode text = (ObjectNode) report.path("textFields");
        text.put("datasetsJson", "[]");
        text.put("templateSource",
                "{\"index.html\":\"<html><body><script>quvi.write('endpoint-1',{})</script></body></html>\"}");

        ReportConversions.Result result = convertOf("ada", new Surface(data));

        assertThat(result.outcome()).isEqualTo(ReportConversions.Outcome.CONVERTED);
        AppManifest manifest = manifests.of(store.liveApp("report-7").orElseThrow().bundleHash()).orElseThrow();
        assertThat(manifest.tools().get("quvi-data")).doesNotContain("CallDataEndpoint", "ReadDataEndpoint");
        assertThat(manifest.dataEndpoints()).isEmpty();
    }

    @Test
    void movingAMovedReportAgainMakesNothingNew() {
        Surface surface = new Surface(report());
        conversions.convert("ada", REPORT, null, surface.report, surface, surface, false);

        ReportConversions.Result again = conversions.convert("ada", REPORT, null, surface.report, surface, surface, false);

        assertThat(again.appId()).isEqualTo("report-7");
        assertThat(surface.created).hasSize(2);
    }

    @Test
    void aDatasetThatCannotBecomeADataEndpointLeavesNoEndpointAndNoApp() {
        Surface surface = new Surface(report());
        surface.failing.add("Top items");

        ReportConversions.Result result = conversions.convert("ada", REPORT, null, surface.report, surface, surface, false);

        assertThat(result.outcome()).isEqualTo(ReportConversions.Outcome.FAILED);
        assertThat(result.reason()).contains("dataset_2").contains("its statement may change data");
        assertThat(surface.live).isEmpty();
        assertThat(surface.deleted).containsExactly("ep1");
        assertThat(store.liveApp("report-7")).isEmpty();
        assertThat(conversions.appOf(REPORT)).isEmpty();
        assertThat(conversions.of("ada")).singleElement()
                .satisfies(r -> assertThat(r.outcome()).isEqualTo(ReportConversions.Outcome.FAILED));

        // 다시 옮기면 실패 줄을 바꾼다.
        surface.failing.clear();
        assertThat(conversions.convert("ada", REPORT, null, surface.report, surface, surface, false).outcome())
                .isEqualTo(ReportConversions.Outcome.CONVERTED);
        assertThat(conversions.of("ada")).hasSize(1);
    }

    @Test
    void anAddressAnyAppHoldsFailsTheMoveBeforeAnyEndpointIsMade() {
        convertOf("bo", 8L, "taken", new Surface(report()));
        Surface surface = new Surface(report());

        ReportConversions.Result result = conversions.convert("ada", REPORT, "taken", surface.report, surface, surface, false);

        assertThat(result.outcome()).isEqualTo(ReportConversions.Outcome.FAILED);
        assertThat(result.reason()).contains("already used");
        assertThat(surface.created).isEmpty();
    }

    private static ObjectNode head(long id, String trigger, Boolean byOwner, String title) {
        ObjectNode head = JsonMappers.DEFAULT.createObjectNode().put("id", id).put("at", "2026-03-0" + id + "T10:00:00")
                .put("trigger", trigger).put("title", title);
        if (byOwner == null) {
            head.putNull("byOwner");
        } else {
            head.put("byOwner", byOwner);
        }
        return head;
    }

    private static ObjectNode definition(String index, String datasetsJson) {
        return JsonMappers.DEFAULT.createObjectNode()
                .put("templateSource", JsonMappers.DEFAULT.createObjectNode().put("index.html", index).toString())
                .put("datasetsJson", datasetsJson);
    }

    @Test
    void theReportsSavedDefinitionsBecomeTheAppsReportVersionsReadingTheCurrentDataEndpoints() {
        ObjectNode data = (ObjectNode) report();
        data.putObject("savedSqlIds").put("__BM_0__", 41).put("__BM_1__", 42);
        // 최근 것이 앞 — 3 은 지금 정의, 2 는 운영자가 주인 자리에서 저장한 다른 화면, 1 은 이력 전의 모습으로 dataset 도 달랐다.
        data.putArray("versions").add(head(3, "SAVE", true, "Monthly sales"))
                .add(head(2, "SAVE", false, "Monthly sales")).add(head(1, "UNTRACKED", null, "Sales"));
        Surface surface = new Surface(data);
        String sameDatasets = "[{\"bookmarkId\":41,\"userQuestion\":\"Sales by month\"},null,"
                + "{\"bookmarkId\":42,\"userQuestion\":\"Top items\"}]";
        surface.versions.put(3L, JsonMappers.DEFAULT.createObjectNode()
                .put("templateSource", data.path("bundle").path("report").path("textFields").path("templateSource").asText())
                .put("datasetsJson", sameDatasets));
        surface.versions.put(2L, definition("<html><head></head><body><h1>Two</h1></body></html>", sameDatasets));
        surface.versions.put(1L, definition("<html><head></head><body><h1>One</h1></body></html>",
                "[{\"sqlQuery\":\"SELECT 1\",\"userQuestion\":\"Old\"}]"));

        ReportConversions.Result result = conversions.convert("ada", REPORT, null, surface.report, surface, surface, false);

        assertThat(result.outcome()).isEqualTo(ReportConversions.Outcome.CONVERTED);
        assertThat(surface.created).as("no Data Endpoint for an old definition").hasSize(2);
        List<Map<String, Object>> kept = jdbc.queryForList("SELECT version_no, bundle_hash, saved_by, app_name, saved_at "
                + "FROM quring_app_report_version WHERE app_id = 'report-7' ORDER BY version_no");
        assertThat(kept).extracting(row -> row.get("SAVED_BY")).containsExactly("UNTRACKED", "OPERATOR", "OWNER");
        assertThat(kept).extracting(row -> row.get("APP_NAME")).containsExactly("Sales", "Monthly sales", "Monthly sales");
        assertThat(kept.get(2).get("BUNDLE_HASH")).as("the current definition is the newest")
                .isEqualTo(store.liveApp("report-7").orElseThrow().bundleHash());
        assertThat(kept.get(2).get("SAVED_AT").toString()).as("quvi-data's wall clock, kept in UTC")
                .startsWith("2026-03-03 01:00:00");
        Map<String, String> two = store.bundleFiles((String) kept.get(1).get("BUNDLE_HASH")).orElseThrow();
        assertThat(two.get("index.html")).contains("<h1>Two</h1>");
        assertThat(two.get("report-datasets.js")).contains("\"datasets\":{\"dataset_0\":\"ep1\",\"dataset_2\":\"ep2\"}");
        assertThat(result.leftOut()).singleElement().asString()
                .startsWith("Report Version 1 of the report read dataset_0, dataset_2 differently from now")
                .doesNotContain("not carried");
    }

    @Test
    void aSavedDefinitionThatCannotBeReadIsNamedOnTheLineAndTheRestAreCarried() {
        ObjectNode data = (ObjectNode) report();
        data.putArray("versions").add(head(2, "SAVE", true, "Monthly sales")).add(head(1, "SAVE", true, "Monthly sales"));
        Surface surface = new Surface(data);
        surface.versions.put(2L, definition("<html><head></head><body><h1>Two</h1></body></html>",
                data.path("bundle").path("report").path("textFields").path("datasetsJson").asText()));

        ReportConversions.Result result = conversions.convert("ada", REPORT, null, surface.report, surface, surface, false);

        assertThat(result.outcome()).isEqualTo(ReportConversions.Outcome.CONVERTED);
        assertThat(result.leftOut()).singleElement().asString().startsWith("1 saved definition (Report Version 1) of "
                + "the report could not be carried: the definition could not be read");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_app_report_version WHERE app_id = 'report-7'",
                Integer.class)).as("version 2, then the current definition").isEqualTo(2);
    }

    @Test
    void anErrorWhileTheSavedDefinitionsAreConvertedLeavesNoAppAndNamesTheDataEndpointItCouldNotDelete() {
        ObjectNode data = (ObjectNode) report();
        data.putArray("versions").add(head(1, "SAVE", true, "Monthly sales"));
        Surface surface = new Surface(data);
        surface.versionsBreak = true;
        surface.undeletable.add("ep2");

        ReportConversions.Result result = convertOf("ada", surface);

        assertThat(result.outcome()).isEqualTo(ReportConversions.Outcome.FAILED);
        assertThat(result.reason()).startsWith("its saved definitions (Report Version) could not be converted")
                .endsWith("could not be deleted: ep2");
        assertThat(surface.deleted).containsExactly("ep1");
        assertThat(store.liveApp("report-7")).isEmpty();
        assertThat(conversions.of("ada")).singleElement().isEqualTo(result);
    }

    @Test
    void aFailedMoveThatCannotBeRecordedStillNamesTheDataEndpointItCouldNotDelete() {
        ObjectNode data = (ObjectNode) report();
        data.putArray("versions").add(head(1, "SAVE", true, "Monthly sales"));
        Surface surface = new Surface(data);
        surface.versionsBreak = true;
        surface.undeletable.add("ep2");

        // 결과 표의 이름을 바꿔 두면 실패 줄을 적지 못한다.
        surface.beforeDelete = () -> jdbc.execute("ALTER TABLE quring_report_move RENAME TO quring_report_move_away");
        ReportConversions.Result result;
        try {
            result = convertOf("ada", surface);
        } finally {
            jdbc.execute("ALTER TABLE quring_report_move_away RENAME TO quring_report_move");
        }

        assertThat(result.outcome()).isEqualTo(ReportConversions.Outcome.FAILED);
        assertThat(result.reason()).endsWith("could not be deleted: ep2");
        assertThat(conversions.of("ada")).isEmpty();
    }
}
