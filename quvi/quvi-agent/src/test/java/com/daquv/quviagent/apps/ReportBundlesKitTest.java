package com.daquv.quviagent.apps;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * invariant — a report moved into an app keeps what the report screen put around its document: the app's page loads the
 * dataset table, then the shared compatibility layer, Chart.js and the chart kit, before any script the report's author
 * wrote (a head with attributes included); a Chart.js the document loads from elsewhere becomes the kit's copy; the bundle
 * carries the shared kit as the repository holds it; the dataset table names the Data Endpoints the document embeds — the
 * only ones its writes may call — and what the screen handed over beside each dataset's rows; a report file where the kit
 * lives is refused.
 *
 * Rule: QAP-C14
 */
class ReportBundlesKitTest {

    // The data script a stored report document carries at its head start, written by the server when the author embedded
    // a read and a write.
    private static final String EMBEDDED = "<script>window.quvi=Object.assign(window.quvi||{},{endpoints:"
            + "{\"ep-old-sales\":{\"endpointId\":\"ep-old-sales\",\"columns\":[],\"rows\":[],\"rowCount\":0},"
            + "\"ep-order\":{\"endpointId\":\"ep-order\",\"columns\":[],\"rows\":[],\"rowCount\":0}},"
            + "datasets:{\"ep-old-sales\":\"dataset_0\"},endpoint:function(id,o){return null;},"
            + "write:function(id,ps){return null;}});window.quvi.queries=window.quvi.endpoints;</script>";

    private static JsonNode report(String index, Map<String, String> more) {
        Map<String, String> vfs = new LinkedHashMap<>();
        vfs.put("index.html", index);
        vfs.putAll(more);
        ArrayNode datasets = JsonMappers.DEFAULT.createArrayNode();
        datasets.addObject().put("sqlQuery", "SELECT m, amt FROM sales").put("userQuestion", "Sales by month")
                .put("label", "Sales").put("columnMetadata", "[{\"name\":\"amt\",\"unit\":\"KRW\"}]");
        ObjectNode data = JsonMappers.DEFAULT.createObjectNode();
        ObjectNode report = data.putObject("bundle").putObject("report");
        report.put("title", "Monthly sales");
        ObjectNode text = report.putObject("textFields");
        text.put("templateSource", JsonMappers.DEFAULT.valueToTree(vfs).toString());
        text.put("datasetsJson", datasets.toString());
        return data;
    }

    private static Map<String, String> bundle(JsonNode report) {
        ReportBundles.Source source = ReportBundles.read(report);
        Map<String, String> out = new TreeMap<>();
        source.bundle(7L, Map.of("dataset_0", "ep-sales"))
                .forEach((path, bytes) -> out.put(path, new String(bytes, StandardCharsets.UTF_8)));
        return out;
    }

    @Test
    void theKitStandsBeforeEveryScriptTheAuthorWrote() {
        String index = "<!DOCTYPE html><html><head lang=\"ko\">" + EMBEDDED
                + "<script src=\"https://cdn.example.com/npm/chart.js@4/dist/chart.umd.min.js\"></script>"
                + "<script>fetch('/api/datasets/dataset_0?month=2026-01');</script></head>"
                + "<body><header>Sales</header><div id=\"c\"></div></body></html>";

        String page = bundle(report(index, Map.of("ui/draw.js", "quvi.chart.bar('#c', {});"))).get("index.html");

        List<String> order = List.of("report-datasets.js", "_kit/report-compat.js", "_kit/vendor/chart.umd.min.js",
                "_kit/report-kit.js", "report-inline-1.js", "report-inline-2.js", "ui/draw.js");
        for (int i = 1; i < order.size(); i++) {
            assertThat(page.indexOf("src=\"" + order.get(i - 1) + "\""))
                    .as(order.get(i - 1) + " before " + order.get(i))
                    .isGreaterThanOrEqualTo(0).isLessThan(page.indexOf("src=\"" + order.get(i) + "\""));
        }
        assertThat(page).doesNotContain("cdn.example.com");
        assertThat(page.indexOf("<head lang=\"ko\">")).isLessThan(page.indexOf("report-datasets.js"));
    }

    @Test
    void theBundleCarriesTheSharedKitAsTheRepositoryHoldsIt() throws IOException {
        Path kit = Path.of("..", "apps", Bundle.KIT_DIR);
        Map<String, String> onDisk = new TreeMap<>();
        try (Stream<Path> files = Files.walk(kit)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                onDisk.put(Bundle.KIT_DIR + "/" + kit.relativize(file).toString().replace('\\', '/'), Files.readString(file));
            }
        }

        Map<String, String> files = bundle(report("<html><head></head><body></body></html>", Map.of()));

        Map<String, String> carried = new TreeMap<>(files);
        carried.keySet().removeIf(path -> !path.startsWith(Bundle.KIT_DIR + "/"));
        assertThat(onDisk).containsKeys(ReportBundles.COMPAT_FILE, ReportBundles.CHART_JS_FILE, ReportBundles.CHART_KIT_FILE);
        assertThat(carried).isEqualTo(onDisk);
    }

    @Test
    void theDatasetTableNamesTheEmbeddedEndpointsAndWhatTheScreenHandedOver() throws IOException {
        Map<String, String> files = bundle(report("<html><head>" + EMBEDDED + "</head><body></body></html>", Map.of()));

        String script = files.get(ReportBundles.DATASETS_FILE);
        JsonNode table = JsonMappers.DEFAULT.readTree(script.substring(script.indexOf('{'), script.lastIndexOf('}') + 1));
        assertThat(table.path("datasets").path("dataset_0").asText()).isEqualTo("ep-sales");
        assertThat(table.path("embedded").toString()).isEqualTo("[\"ep-old-sales\",\"ep-order\"]");
        assertThat(table.path("labels").path("dataset_0").path("label").asText()).isEqualTo("Sales");
        assertThat(table.path("labels").path("dataset_0").path("columnMetadata").asText())
                .isEqualTo("[{\"name\":\"amt\",\"unit\":\"KRW\"}]");
    }

    @Test
    void aDocumentWithoutADataScriptEmbedsNothing() throws IOException {
        Map<String, String> files = bundle(report("<html><head><script>quvi.write('ep-x', {});</script></head></html>",
                Map.of()));

        String script = files.get(ReportBundles.DATASETS_FILE);
        JsonNode table = JsonMappers.DEFAULT.readTree(script.substring(script.indexOf('{'), script.lastIndexOf('}') + 1));
        assertThat(table.path("embedded").isArray()).isTrue();
        assertThat(table.path("embedded")).isEmpty();
    }

    @Test
    void aReportFileWhereTheKitLivesIsRefused() {
        assertThatThrownBy(() -> ReportBundles.read(report("<html></html>", Map.of("_kit/report-compat.js", "x"))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("_kit/");
    }
}
