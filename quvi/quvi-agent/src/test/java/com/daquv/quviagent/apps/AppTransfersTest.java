package com.daquv.quviagent.apps;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.group.GroupRows;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * invariant — an app is exported only by its owner, as one file holding its manifest, its bundle and the definition of each
 * Data Endpoint of the owner's it calls, and nothing of rows, owner or sharing; importing that file, or a report file the
 * report screen exported, always makes a new PERSONAL app of the importer at a free address, with new Data Endpoints the
 * importer made from the file's queries and the bundle pointing at them; when one query cannot become a Data Endpoint the
 * ones made are deleted and no app is left.
 *
 * Rule: QAP-C18, QAP-C19
 */
@SpringBootTest
class AppTransfersTest {

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private AppTransfers transfers;
    @Autowired
    private ReportConversions conversions;
    @Autowired
    private AppSharing sharing;
    @Autowired
    private AppStore store;
    @Autowired
    private AppManifests manifests;
    @Autowired
    private AppLimits limits;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM quring_report_move");
        jdbc.update("DELETE FROM quring_app_share_target");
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

    /** 한 사람의 데이터 표면 대신 — 만든 endpoint 를 정의째 기억해 ListDataEndpoints 로 돌려주고, 정해 둔 질문은 만들기를 거절한다. */
    private static final class Surface implements ReportConversions.DataSurface, ReportConversions.Definitions,
            ReportConversions.Endpoints {
        private static int next;
        final JsonNode report;
        final Map<String, ObjectNode> live = new LinkedHashMap<>();
        final List<Map<String, Object>> created = new ArrayList<>();
        final List<String> deleted = new ArrayList<>();
        final Set<String> failing = new HashSet<>();

        Surface(JsonNode report) {
            this.report = report;
        }

        @Override
        public JsonNode version(long reportId, long versionId) {
            return null;
        }

        @Override
        public String create(String owner, ReportBundles.Dataset dataset) {
            return call("CreateDataEndpoint", dataset.createArguments()).path("endpointId").asText();
        }

        @Override
        public void share(String endpointId, String visibility, List<String> users) {
        }

        @Override
        public List<String> delete(java.util.Collection<String> endpointIds) {
            endpointIds.forEach(id -> {
                live.remove(id);
                deleted.add(id);
            });
            return List.of();
        }

        @Override
        public JsonNode call(String tool, Map<String, Object> arguments) {
            ObjectNode out = JsonMappers.DEFAULT.createObjectNode();
            switch (tool) {
                case "ReadMyReport" -> out.put("success", true).set("data", report);
                case "ListDataEndpoints" -> {
                    ArrayNode endpoints = out.putArray("endpoints");
                    live.values().forEach(endpoints::add);
                    endpoints.addObject().put("endpointId", "endpoint-0000000000ff").put("owner", "cy")
                            .put("question", "Someone else's").put("sql", "SELECT 1");
                }
                case "CreateDataEndpoint" -> {
                    if (failing.contains((String) arguments.get("question"))) {
                        throw new ReportConversions.Refused("the SQL did not run, so nothing was saved");
                    }
                    String id = String.format("endpoint-%012x", ++next);
                    created.add(arguments);
                    ObjectNode endpoint = JsonMappers.DEFAULT.createObjectNode().put("endpointId", id)
                            .put("question", (String) arguments.get("question"))
                            .put("sql", arguments.containsKey("sql") ? (String) arguments.get("sql") : "SELECT saved");
                    Object declared = arguments.get("parameters");
                    if (declared != null) {
                        endpoint.putObject("parameters").putObject("properties").putObject("month");
                        endpoint.set("declarations", JsonMappers.DEFAULT.valueToTree(declared));
                    }
                    live.put(id, endpoint);
                    out.put("endpointId", id).putArray("rows").addObject().put("m", "2026-01");
                }
                case "DeleteDataEndpoint" -> {
                    String id = (String) arguments.get("endpointId");
                    live.remove(id);
                    deleted.add(id);
                    out.put("deleted", id);
                }
                default -> throw new ReportConversions.Refused("no tool " + tool);
            }
            return out;
        }
    }

    // ReadMyReport 의 답 — bundle 이 보고서 화면이 내보내는 파일 그대로다.
    private static ObjectNode report() {
        Map<String, String> vfs = new LinkedHashMap<>();
        vfs.put("index.html", "<html><head><title>S</title></head><body><div id=\"c\"></div>"
                + "<script>fetch('/api/datasets/dataset_0')</script></body></html>");
        vfs.put("ui/chart.js", "draw();");
        ArrayNode datasets = JsonMappers.DEFAULT.createArrayNode();
        datasets.addObject().put("bookmarkId", "__BM_0__").put("userQuestion", "Sales by month");
        datasets.addObject().put("bookmarkId", "__BM_1__").put("userQuestion", "Top items");

        ObjectNode data = JsonMappers.DEFAULT.createObjectNode();
        ObjectNode bundle = data.putObject("bundle");
        bundle.put("bundleVersion", 1);
        ObjectNode report = bundle.putObject("report");
        report.put("title", "Monthly sales").put("bookmarkPlaceholder", "__BM_0__");
        ObjectNode text = report.putObject("textFields");
        text.put("templateSource", JsonMappers.DEFAULT.valueToTree(vfs).toString());
        text.put("datasetsJson", datasets.toString());
        ArrayNode bookmarks = bundle.putArray("bookmarks");
        bookmarks.addObject().put("placeholder", "__BM_0__").put("originalQuestion", "Sales by month")
                .put("formatFieldsJson", "[{\"fieldName\":\"month\",\"type\":\"DATE\",\"originalValue\":\"202601\"}]")
                .put("sqlTemplate", "SELECT m, amt FROM sales WHERE m = '{{month}}'")
                .put("originalSql", "SELECT m, amt FROM sales WHERE m = '202601'");
        bookmarks.addObject().put("placeholder", "__BM_1__").put("originalQuestion", "Top items")
                .put("formatFieldsJson", "[]").putNull("sqlTemplate").put("originalSql", "SELECT item FROM items");
        return data;
    }

    private String movedReportOf(String owner, Surface surface) {
        ReportConversions.Result moved = conversions.convert(owner, 7L, null, surface.report, surface, surface, false);
        assertThat(moved.outcome()).isEqualTo(ReportConversions.Outcome.CONVERTED);
        return moved.appId();
    }

    @Test
    void anOwnedAppRoundTripsThroughItsFileIntoANewAppWithNewDataEndpoints() throws Exception {
        Surface ada = new Surface(report());
        String appId = movedReportOf("ada", ada);
        List<String> adaEndpoints = List.copyOf(ada.live.keySet());

        AppTransfers.Exported exported = transfers.export("ada", appId, ada);

        JsonNode file = JsonMappers.DEFAULT.readTree(exported.file());
        assertThat(file.path("format").asText()).isEqualTo(AppTransfers.FORMAT);
        assertThat(file.path("manifest").path("id").asText()).isEqualTo("report-7");
        assertThat(file.path("files").has("index.html")).isTrue();
        assertThat(file.path("files").has("manifest.json")).isFalse();
        assertThat(exported.endpointIds()).containsExactlyElementsOf(adaEndpoints);
        JsonNode first = file.path("dataEndpoints").get(0);
        assertThat(first.path("sql").asText()).isEqualTo("SELECT m, amt FROM sales WHERE m = '{{month}}'");
        assertThat(first.path("declarations").get(0).path("default").asText()).isEqualTo("202601");
        assertThat(first.path("writes").asBoolean()).isFalse();
        // 행·주인·공유는 싣지 않는다 — 남이 공유한 endpoint 는 번들이 부르지 않으면 말하지도 않는다.
        assertThat(file.fieldNames()).toIterable()
                .containsExactly("format", "formatVersion", "exportedAt", "manifest", "files", "dataEndpoints");
        assertThat(file.path("manifest").fieldNames()).toIterable()
                .containsExactly("id", "name", "icon", "starters", "tools", "dataEndpoints");
        assertThat(file.path("manifest").path("dataEndpoints")).extracting(JsonNode::asText)
                .containsExactlyElementsOf(adaEndpoints);
        assertThat(first.fieldNames()).toIterable()
                .containsExactly("endpointId", "question", "sql", "parameters", "declarations", "writes");
        assertThat(exported.notCarried()).isEmpty();

        Surface bo = new Surface(null);
        AppTransfers.Plan plan = transfers.planImport("bo", exported.file());
        assertThat(plan.fromReport()).isFalse();
        // ada 의 앱이 report-7 을 쥐었다 — 가져오기는 그 앱을 건드리지 않고 다음 빈 주소로 간다.
        assertThat(plan.address()).isEqualTo("report-7-2");
        assertThat(bo.created).isEmpty();

        AppTransfers.Imported imported = transfers.commitImport("bo", plan, bo);

        assertThat(imported.appId()).isEqualTo("report-7-2");
        AppStore.View app = store.liveApp("report-7-2").orElseThrow();
        assertThat(app.ownerUserId()).isEqualTo("bo");
        assertThat(app.visibility()).isEqualTo(AppVisibility.PERSONAL);
        assertThat(app.name()).isEqualTo("Monthly sales");
        assertThat(app.icon()).isEqualTo("chart-column");
        assertThat(manifests.of(app.bundleHash()).orElseThrow().tools())
                .isEqualTo(manifests.of(store.liveApp(appId).orElseThrow().bundleHash()).orElseThrow().tools());
        assertThat(bo.created).hasSize(2);
        assertThat(bo.created.get(0)).containsEntry("sql", "SELECT m, amt FROM sales WHERE m = '{{month}}'")
                .containsKey("parameters");
        List<String> boEndpoints = List.copyOf(bo.live.keySet());
        assertThat(boEndpoints).doesNotContainAnyElementsOf(adaEndpoints);
        // The host opens only the ids the import made — the exporter's ids mean nothing here.
        assertThat(manifests.of(app.bundleHash()).orElseThrow().dataEndpoints()).containsExactlyElementsOf(boEndpoints);
        String datasets = store.bundleFiles(app.bundleHash()).orElseThrow().get("report-datasets.js");
        assertThat(datasets).contains(boEndpoints.get(0), boEndpoints.get(1));
        adaEndpoints.forEach(id -> assertThat(datasets).doesNotContain(id));
        assertThat(imported.endpoints()).extracting(AppTransfers.Made::from).containsExactlyElementsOf(adaEndpoints);
        assertThat(store.liveApp(appId).orElseThrow().ownerUserId()).isEqualTo("ada");
    }

    @Test
    void anAppSharedWithThePersonOrOneWithNoOwnerIsNotExported() {
        Surface ada = new Surface(report());
        String appId = movedReportOf("ada", ada);
        sharing.share("ada", appId, "USERS", List.of("bo"), null);
        Map<String, byte[]> raw = new LinkedHashMap<>();
        raw.put("index.html", "<html></html>".getBytes(StandardCharsets.UTF_8));
        raw.put(Bundle.MANIFEST, "{\"id\":\"org-app\",\"name\":\"Org\"}".getBytes(StandardCharsets.UTF_8));
        Bundle bundle = Bundle.of(raw, limits);
        store.putBundle(bundle);
        store.create(AppManifest.of("org-app", "Org", null, null, null, null), bundle.hash());

        assertThatThrownBy(() -> transfers.export("bo", appId, new Surface(null)))
                .isInstanceOfSatisfying(AppTransfers.Rejected.class,
                        e -> assertThat(e.kind()).isEqualTo(AppTransfers.Kind.NOT_FOUND));
        assertThatThrownBy(() -> transfers.export("ada", "org-app", ada))
                .isInstanceOfSatisfying(AppTransfers.Rejected.class,
                        e -> assertThat(e.kind()).isEqualTo(AppTransfers.Kind.NOT_FOUND));
    }

    @Test
    void aReportFileTheReportScreenExportedImportsAsAnAppTheWayAMovedReportIs() throws Exception {
        byte[] file = JsonMappers.DEFAULT.writeValueAsBytes(report().get("bundle"));
        Surface bo = new Surface(null);

        AppTransfers.Plan plan = transfers.planImport("bo", file);
        AppTransfers.Imported imported = transfers.commitImport("bo", plan, bo);

        assertThat(plan.fromReport()).isTrue();
        assertThat(imported.appId()).isEqualTo("report-imported");
        AppStore.View app = store.liveApp("report-imported").orElseThrow();
        assertThat(app.ownerUserId()).isEqualTo("bo");
        assertThat(app.name()).isEqualTo("Monthly sales");
        assertThat(app.icon()).isEqualTo("chart-column");
        assertThat(manifests.of(app.bundleHash()).orElseThrow().tools()).isEqualTo(Map.of("quvi-data",
                List.of("CallDataEndpoint", "ReadDataEndpoint", "PlanReportPptx", "ExportReportPptx", "ExportReportHtml")));
        // 그 배포의 Saved SQL id 는 여기서 뜻이 없다 — 쓴 그대로의 문장과 선언으로 만든다.
        assertThat(bo.created).hasSize(2).allSatisfy(args -> assertThat(args).containsKey("sql")
                .doesNotContainKey("savedSqlId"));
        assertThat(bo.created.get(0).get("parameters").toString())
                .isEqualTo("[{\"name\":\"month\",\"type\":\"DATE\",\"default\":\"202601\"}]");
        Map<String, String> files = store.bundleFiles(app.bundleHash()).orElseThrow();
        List<String> made = List.copyOf(bo.live.keySet());
        assertThat(files.get("report-datasets.js")).contains("\"dataset_0\":\"" + made.get(0) + "\"",
                "\"dataset_1\":\"" + made.get(1) + "\"").doesNotContain("reportId");
        assertThat(files).containsKeys("_kit/report-compat.js", "report-document.js");

        // 같은 파일을 다시 가져오면 또 새 앱이다 — 합치지 않는다.
        Surface again = new Surface(null);
        assertThat(transfers.commitImport("bo", transfers.planImport("bo", file), again).appId())
                .isEqualTo("report-imported-2");
    }

    @Test
    void aQueryThatCannotBecomeADataEndpointLeavesNoEndpointAndNoApp() throws Exception {
        byte[] file = JsonMappers.DEFAULT.writeValueAsBytes(report().get("bundle"));
        Surface bo = new Surface(null);
        bo.failing.add("Top items");
        AppTransfers.Plan plan = transfers.planImport("bo", file);

        assertThatThrownBy(() -> transfers.commitImport("bo", plan, bo))
                .isInstanceOfSatisfying(AppTransfers.Rejected.class, e -> {
                    assertThat(e.kind()).isEqualTo(AppTransfers.Kind.FAILED);
                    assertThat(e.getMessage()).contains("dataset_1").contains("the SQL did not run")
                            .endsWith("Nothing was kept");
                });

        assertThat(bo.live).isEmpty();
        assertThat(bo.deleted).hasSize(1);
        assertThat(store.liveApp("report-imported")).isEmpty();
    }

    @Test
    void aDeletedAppAddressIsSkippedWhenPickingAFreeAddressForImport() throws Exception {
        byte[] file = JsonMappers.DEFAULT.writeValueAsBytes(report().get("bundle"));
        Surface first = new Surface(null);
        assertThat(transfers.commitImport("bo", transfers.planImport("bo", file), first).appId())
                .isEqualTo("report-imported");
        assertThat(store.delete("report-imported")).isTrue();

        Surface afterDelete = new Surface(null);
        AppTransfers.Plan plan = transfers.planImport("bo", file);
        assertThat(plan.address()).isEqualTo("report-imported-2");
        assertThat(transfers.commitImport("bo", plan, afterDelete).appId())
                .isEqualTo("report-imported-2");
    }

    @Test
    void aFileThatIsNeitherAnAppNorAReportIsRefusedBeforeAnythingIsMade() {
        Surface bo = new Surface(null);

        assertThatThrownBy(() -> transfers.planImport("bo", "{\"hello\":1}".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOfSatisfying(AppTransfers.Rejected.class,
                        e -> assertThat(e.kind()).isEqualTo(AppTransfers.Kind.INVALID));
        assertThat(bo.created).isEmpty();
    }
}
