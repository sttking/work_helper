package com.daquv.quviagent.apps;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.group.GroupRows;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * invariant — one synthetic report that has every feature a report had (a kit chart, declared parameters with a date among
 * them, a write its document embeds, auto refresh on a cron) moves through the real move whole, and each feature stands on
 * the app it becomes: every dataset is a Data Endpoint of the owner's made with that dataset's statement and parameters,
 * while the embedded write keeps the Data Endpoint it already was and is never made again; the manifest declares
 * CallDataEndpoint and the general tools Share makes its PowerPoint and HTML with, and lists the Data Endpoints it may call
 * with it — the datasets' and the embedded write, no other (the host refuses any other id); the page loads the shared compatibility
 * layer and the action bar before any script the report's author wrote; the auto refresh is one SCHEDULE trigger of the
 * owner on the report's own cron that names the datasets' Data Endpoints and never the write; a person the app is shared
 * with copies it into a new PERSONAL app of their own that runs the same bundle; and the owner's export comes back through
 * an import as a new app whose bundle and whose listed Data Endpoints are only ones the import made, the write made again as
 * a write.
 *
 * <p>The bundle the move makes is kept as {@code apps/_test/fixtures/synthetic-report-app.json}, which the app-side test
 * runs in the fake host — this class locks that the file is what the move makes.
 *
 * Rule: QAP-C9, QAP-C10, QAP-C11, QAP-C14, QAP-C16, QAP-C17, QAP-C18, QAP-C19, QAP-I11
 */
@SpringBootTest
class SyntheticReportMoveTest {

    private static final Path FIXTURES = Path.of("..", "apps", "_test", "fixtures");
    private static final Path REPORT_FILE = FIXTURES.resolve("synthetic-report.json");
    private static final Path APP_FILE = FIXTURES.resolve("synthetic-report-app.json");
    private static final boolean REGENERATE = Boolean.getBoolean("synthetic.report.regenerate");
    private static final TypeReference<TreeMap<String, String>> FILES = new TypeReference<>() { };

    private static final long REPORT = 7L;
    private static final String APP = "report-7";
    private static final String WRITE = "endpoint-0000000000e1";
    private static final String SALES = "endpoint-000000000a01";
    private static final String BRANCHES = "endpoint-000000000a02";

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ReportMoves moves;
    @Autowired
    private AppStore store;
    @Autowired
    private AppManifests manifests;
    @Autowired
    private AppSharing sharing;
    @Autowired
    private AppTransfers transfers;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM quring_report_move");
        jdbc.update("DELETE FROM quring_trigger_fire");
        jdbc.update("DELETE FROM quring_trigger");
        jdbc.update("DELETE FROM quring_text_store WHERE entity_type = 'trigger'");
        jdbc.update("DELETE FROM quring_app_share_target");
        jdbc.update("DELETE FROM quring_app_share_group");
        jdbc.update("DELETE FROM quring_app_star");
        jdbc.update("DELETE FROM quring_app_mark");
        jdbc.update("DELETE FROM quring_text_store WHERE entity_type IN ('app_bundle', 'app_folders')");
        jdbc.update("DELETE FROM quring_app");
        jdbc.update("DELETE FROM quring_app_bundle");
        TestPermissions.clear(jdbc);
        GroupRows.clear(jdbc);
        for (String id : List.of("ada", "bo")) {
            TestPermissions.account(jdbc, id);
            GroupRows.reach(jdbc, id, 1L);
        }
    }

    /**
     * 한 사람의 데이터 표면 대신 — 그 사람의 보고서 하나와 Data Endpoint 를 들고, 만든 endpoint 는 정의째 기억해 ListDataEndpoints 로
     * 돌려준다. 쓰는 문장으로 만든 endpoint 는 승인을 기다린다. id 는 표면마다 다른 줄({@code series})에서 난다.
     */
    private static final class Surface implements ReportConversions.DataSurface, ReportConversions.Definitions,
            ReportConversions.Endpoints {
        final int series;
        final JsonNode report;
        final Map<String, ObjectNode> live = new LinkedHashMap<>();
        final List<Map<String, Object>> created = new ArrayList<>();
        int next;

        Surface(int series, JsonNode fixture) {
            this.series = series;
            this.report = fixture == null ? null : fixture.path("report");
            if (fixture != null) {
                fixture.path("ownerEndpoints").forEach(e -> live.put(e.path("endpointId").asText(), (ObjectNode) e.deepCopy()));
            }
        }

        @Override
        public JsonNode version(long reportId, long versionId) {
            return null;
        }

        @Override
        public String create(String owner, ReportBundles.Dataset dataset) {
            JsonNode made = call("CreateDataEndpoint", dataset.createArguments());
            if (made.path("confirmRequired").asBoolean(false)) {
                live.remove(made.path("endpointId").asText());
                throw new ReportConversions.Refused("its statement changes data, and a dataset only reads");
            }
            return made.path("endpointId").asText();
        }

        @Override
        public void share(String endpointId, String visibility, List<String> users) {
        }

        @Override
        public List<String> delete(java.util.Collection<String> endpointIds) {
            endpointIds.forEach(live::remove);
            return List.of();
        }

        @Override
        public JsonNode call(String tool, Map<String, Object> arguments) {
            ObjectNode out = JsonMappers.DEFAULT.createObjectNode();
            switch (tool) {
                case "ListMyReports" -> out.put("success", true).putObject("data").putArray("items").addObject()
                        .put("id", REPORT).put("title", report.path("bundle").path("report").path("title").asText())
                        .putNull("shareScope").putNull("folder").put("dashboard", false);
                case "ReadMyReport" -> out.put("success", true).set("data", report);
                case "ListDataEndpoints" -> {
                    ArrayNode endpoints = out.putArray("endpoints");
                    live.values().forEach(endpoints::add);
                }
                case "CreateDataEndpoint" -> {
                    created.add(arguments);
                    String id = String.format("endpoint-%010x%02x", series, ++next);
                    String sql = (String) arguments.get("sql");
                    ObjectNode endpoint = JsonMappers.DEFAULT.createObjectNode().put("endpointId", id)
                            .put("question", (String) arguments.get("question")).put("sql", sql);
                    Object declared = arguments.get("parameters");
                    if (declared != null) {
                        ObjectNode properties = endpoint.putObject("parameters").putObject("properties");
                        JsonMappers.DEFAULT.valueToTree(declared)
                                .forEach(p -> properties.putObject(p.path("name").asText()));
                        endpoint.set("declarations", JsonMappers.DEFAULT.valueToTree(declared));
                    }
                    out.put("endpointId", id);
                    if (sql.startsWith("UPDATE")) {
                        endpoint.putObject("write");
                        out.put("confirmRequired", true);
                    } else {
                        out.putArray("rows");
                    }
                    live.put(id, endpoint);
                }
                case "UpdateDataEndpoint" -> out.put("endpointId", (String) arguments.get("endpointId"));
                case "DeleteDataEndpoint" -> {
                    live.remove((String) arguments.get("endpointId"));
                    out.put("deleted", (String) arguments.get("endpointId"));
                }
                default -> throw new ReportConversions.Refused("no tool " + tool);
            }
            return out;
        }
    }

    private static JsonNode fixture() throws IOException {
        return JsonMappers.DEFAULT.readTree(REPORT_FILE.toFile());
    }

    private ReportMoves.Line move(Surface surface) {
        ReportMoves.Line line = moves.move("ada", REPORT, surface.report, surface, surface, false);
        assertThat(line.outcome()).isEqualTo(ReportConversions.Outcome.CONVERTED);
        assertThat(line.appId()).isEqualTo(APP);
        return line;
    }

    private Map<String, String> filesOf(String appId) {
        return new TreeMap<>(store.bundleFiles(store.liveApp(appId).orElseThrow().bundleHash()).orElseThrow());
    }

    // 공유 _kit/ 은 저장소의 apps/_kit 그대로 실린다(ReportBundlesKitTest) — 시험 파일에는 그 밖의 파일만 둔다.
    private static Map<String, String> ownFiles(Map<String, String> files) {
        Map<String, String> own = new TreeMap<>(files);
        own.keySet().removeIf(path -> path.startsWith(Bundle.KIT_DIR + "/"));
        return own;
    }

    private static JsonNode datasetTable(Map<String, String> files) throws IOException {
        String script = files.get(ReportBundles.DATASETS_FILE);
        return JsonMappers.DEFAULT.readTree(script.substring(script.indexOf('{'), script.lastIndexOf('}') + 1));
    }

    @Test
    void theBundleTheAppSideTestRunsIsTheOneTheMoveMakes() throws IOException {
        move(new Surface(0xa, fixture()));

        Map<String, String> own = ownFiles(filesOf(APP));
        if (REGENERATE) {
            Files.writeString(APP_FILE, JsonMappers.DEFAULT.writerWithDefaultPrettyPrinter().writeValueAsString(own) + "\n",
                    StandardCharsets.UTF_8);
        }
        assertThat(own).as("the move no longer makes %s — if that change is meant, rewrite it with "
                + "-Dsynthetic.report.regenerate=true and run apps' npm test on it", APP_FILE)
                .isEqualTo(JsonMappers.DEFAULT.readValue(APP_FILE.toFile(), FILES));
    }

    @Test
    void eachDatasetBecomesADataEndpointWithItsParameters_andTheEmbeddedWriteKeepsItsOwn() throws IOException {
        Surface surface = new Surface(0xa, fixture());

        ReportMoves.Line line = move(surface);

        assertThat(line.partly()).as("nothing was left out: %s", line.leftOut()).isFalse();
        AppStore.View app = store.liveApp(APP).orElseThrow();
        assertThat(app.ownerUserId()).isEqualTo("ada");
        assertThat(app.visibility()).isEqualTo(AppVisibility.PERSONAL);
        assertThat(app.name()).isEqualTo("Branch sales");
        assertThat(surface.created).hasSize(2);
        assertThat(surface.created.get(0)).containsEntry("question", "Sales by month since a day")
                .containsEntry("sql", "SELECT m, amt FROM sales WHERE sold_on >= '{{since}}' AND sold_on <= '{{today}}'");
        // 서버가 매번 계산하는 날짜(today)는 선언이 아니다.
        assertThat(surface.created.get(0).get("parameters").toString())
                .isEqualTo("[{\"name\":\"since\",\"type\":\"DATE\",\"default\":\"2026-01-01\"}]");
        assertThat(surface.created.get(1).get("parameters").toString())
                .isEqualTo("[{\"name\":\"top\",\"type\":\"INTEGER\",\"default\":5}]");
        assertThat(surface.live).containsKeys(SALES, BRANCHES, WRITE);

        Map<String, String> files = filesOf(APP);
        JsonNode table = datasetTable(files);
        assertThat(table.path("datasets").toString())
                .isEqualTo("{\"dataset_0\":\"" + SALES + "\",\"dataset_1\":\"" + BRANCHES + "\"}");
        assertThat(table.path("embedded").toString()).isEqualTo("[\"" + WRITE + "\"]");
        assertThat(table.path("labels").path("dataset_0").path("label").asText()).isEqualTo("Monthly sales");
        assertThat(files.get("ui/main.js")).contains("quvi.write('" + WRITE + "'");
    }

    @Test
    void theManifestDeclaresTheDataEndpointToolsAndTheToolsShareMakesItsFilesWith() throws IOException {
        move(new Surface(0xa, fixture()));

        AppManifest manifest = manifests.of(store.liveApp(APP).orElseThrow().bundleHash()).orElseThrow();
        assertThat(manifest.tools()).isEqualTo(Map.of("quvi-data",
                List.of("CallDataEndpoint", "ReadDataEndpoint", "PlanReportPptx", "ExportReportPptx", "ExportReportHtml")));
    }

    @Test
    void theManifestListsTheDataEndpointsItsDatasetsAndItsEmbeddedWriteAreAndNoOther() throws IOException {
        move(new Surface(0xa, fixture()));

        AppManifest manifest = manifests.of(store.liveApp(APP).orElseThrow().bundleHash()).orElseThrow();
        assertThat(manifest.dataEndpoints()).containsExactly(SALES, BRANCHES, WRITE);
        // 호환 층이 부를 수 있는 것 전부가 선언에 있고, 선언은 그보다 넓지 않다.
        JsonNode table = datasetTable(filesOf(APP));
        Set<String> reachable = new LinkedHashSet<>();
        table.path("datasets").forEach(id -> reachable.add(id.asText()));
        table.path("embedded").forEach(id -> reachable.add(id.asText()));
        assertThat(manifest.dataEndpoints()).containsExactlyElementsOf(reachable);
    }

    @Test
    void thePageLoadsTheCompatibilityLayerAndTheActionBarBeforeTheAuthorsScripts() throws IOException {
        move(new Surface(0xa, fixture()));

        Map<String, String> files = filesOf(APP);
        String page = files.get("index.html");
        List<String> order = List.of(ReportBundles.DATASETS_FILE, ReportBundles.COMPAT_FILE, ReportBundles.LAYOUT_FILE,
                ReportBundles.ACTIONS_FILE, ReportBundles.CHART_KIT_FILE, "report-inline-1.js",
                ReportScripts.HANDLERS_FILE, "ui/main.js");
        for (int i = 1; i < order.size(); i++) {
            assertThat(page.indexOf("src=\"" + order.get(i - 1) + "\"")).as(order.get(i - 1) + " before " + order.get(i))
                    .isGreaterThanOrEqualTo(0).isLessThan(page.indexOf("src=\"" + order.get(i) + "\""));
        }
        assertThat(page).doesNotContain("<script>").doesNotContain("onclick");
        assertThat(files.get("report-inline-1.js")).startsWith("window.quvi=Object.assign(").contains(WRITE);
        assertThat(files).containsKeys(ReportBundles.COMPAT_FILE, ReportBundles.ACTIONS_FILE, ReportBundles.LAYOUT_FILE,
                ReportBundles.CHART_KIT_FILE, ReportBundles.DOCUMENT_FILE);
    }

    @Test
    void theAutoRefreshIsOneScheduleTriggerOfTheOwnerOverTheDatasetsOnly() throws IOException {
        Surface surface = new Surface(0xa, fixture());
        move(surface);

        List<Map<String, Object>> made = jdbc.queryForList("SELECT owner_id, universe_id, source_kind, cron_expr, skill_nm, "
                + "trigger_nm FROM quring_trigger");
        assertThat(made).singleElement().satisfies(t -> {
            assertThat(t.get("OWNER_ID")).isEqualTo("ada");
            assertThat(((Number) t.get("UNIVERSE_ID")).longValue()).isEqualTo(1L);
            assertThat(t.get("SOURCE_KIND")).isEqualTo("SCHEDULE");
            assertThat(t.get("CRON_EXPR")).isEqualTo("0 0 8 * * MON-FRI");
            assertThat(t.get("SKILL_NM")).isEqualTo("App Refresh");
            assertThat(t.get("TRIGGER_NM")).isEqualTo("Refresh Branch sales");
        });
        String message = jdbc.queryForObject("SELECT content FROM quring_text_store WHERE entity_type = 'trigger'",
                String.class);
        assertThat(message).contains("App: " + APP).contains(SALES).contains(BRANCHES).doesNotContain(WRITE);

        moves.move("ada", REPORT, surface.report, surface, surface, false);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_trigger", Integer.class)).isEqualTo(1);
    }

    @Test
    void aPersonTheAppIsSharedWithCopiesItIntoANewPersonalAppOfTheirsThatRunsTheSameBundle() throws IOException {
        move(new Surface(0xa, fixture()));
        sharing.share("ada", APP, "USERS", List.of("bo"), null);

        AppStore.View copy = sharing.copy("bo", APP);

        assertThat(copy.id()).isNotEqualTo(APP);
        assertThat(copy.ownerUserId()).isEqualTo("bo");
        assertThat(copy.visibility()).isEqualTo(AppVisibility.PERSONAL);
        Map<String, String> original = filesOf(APP);
        Map<String, String> copied = filesOf(copy.id());
        original.remove(Bundle.MANIFEST);
        copied.remove(Bundle.MANIFEST);
        assertThat(copied).isEqualTo(original);
        assertThat(manifests.of(copy.bundleHash()).orElseThrow().tools())
                .isEqualTo(manifests.of(store.liveApp(APP).orElseThrow().bundleHash()).orElseThrow().tools());
        assertThat(manifests.of(copy.bundleHash()).orElseThrow().dataEndpoints()).containsExactly(SALES, BRANCHES, WRITE);
        assertThat(store.liveApp(APP).orElseThrow().ownerUserId()).isEqualTo("ada");
    }

    @Test
    void theOwnersExportComesBackAsANewAppReadingOnlyDataEndpointsTheImportMade() throws IOException {
        Surface moved = new Surface(0xa, fixture());
        move(moved);

        AppTransfers.Exported exported = transfers.export("ada", APP, moved);

        assertThat(exported.endpointIds()).containsExactlyInAnyOrder(SALES, BRANCHES, WRITE);
        assertThat(exported.notCarried()).isEmpty();
        JsonNode file = JsonMappers.DEFAULT.readTree(exported.file());
        assertThat(file.path("manifest").path("dataEndpoints")).extracting(JsonNode::asText)
                .containsExactly(SALES, BRANCHES, WRITE);
        assertThat(file.path("dataEndpoints")).filteredOn(e -> e.path("endpointId").asText().equals(WRITE))
                .singleElement().satisfies(e -> assertThat(e.path("writes").asBoolean()).isTrue());

        // 다른 환경 — 그 사람이 아무 endpoint 도 갖지 않은 데이터 표면.
        Surface elsewhere = new Surface(0xb, null);
        AppTransfers.Plan plan = transfers.planImport("ada", exported.file());
        AppTransfers.Imported imported = transfers.commitImport("ada", plan, elsewhere);

        assertThat(imported.appId()).isEqualTo(APP + "-2");
        AppStore.View app = store.liveApp(imported.appId()).orElseThrow();
        assertThat(app.ownerUserId()).isEqualTo("ada");
        assertThat(app.visibility()).isEqualTo(AppVisibility.PERSONAL);
        assertThat(manifests.of(app.bundleHash()).orElseThrow().tools())
                .isEqualTo(manifests.of(store.liveApp(APP).orElseThrow().bundleHash()).orElseThrow().tools());
        assertThat(imported.endpoints()).hasSize(3);
        assertThat(imported.endpoints()).filteredOn(AppTransfers.Made::writes).singleElement().satisfies(w -> {
            assertThat(w.from()).isEqualTo(WRITE);
            assertThat(w.active()).as("a write waits for the person's approval").isFalse();
        });
        Map<String, String> replaced = new LinkedHashMap<>();
        imported.endpoints().forEach(m -> replaced.put(m.from(), m.endpointId()));
        assertThat(replaced.values()).allSatisfy(id -> assertThat(id).startsWith("endpoint-000000000b"));
        // 호스트가 여는 id 도 본문의 id 와 함께 새 id 로 옮겨 간다 — 옛 id 가 남으면 앱의 읽기가 모두 거절된다.
        assertThat(manifests.of(app.bundleHash()).orElseThrow().dataEndpoints())
                .containsExactly(replaced.get(SALES), replaced.get(BRANCHES), replaced.get(WRITE));

        // 새 앱의 번들은 옛 id 자리마다 새 id 를 든 것 말고는 옮긴 앱과 같다.
        Map<String, String> expected = filesOf(APP);
        expected.replaceAll((path, text) -> {
            String out = text;
            for (Map.Entry<String, String> id : replaced.entrySet()) {
                out = out.replace(id.getKey(), id.getValue());
            }
            return out;
        });
        Map<String, String> got = filesOf(imported.appId());
        expected.remove(Bundle.MANIFEST);
        got.remove(Bundle.MANIFEST);
        assertThat(got).isEqualTo(expected);
        assertThat(String.join("\n", got.values())).doesNotContain(SALES).doesNotContain(BRANCHES).doesNotContain(WRITE);
        assertThat(datasetTable(got).path("embedded").get(0).asText()).isEqualTo(replaced.get(WRITE));
    }
}
