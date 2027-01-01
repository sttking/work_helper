package com.daquv.quviagent.apps;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * invariant — a report moved into an app keeps the report screen's own actions: the app's page loads the screen reader and
 * the action bar right after the compatibility layer, before any script the report's author wrote, so the bar takes the
 * layer's host calls first; the bundle carries the report's document as the report screen received it — its inline scripts,
 * its styles and its data and view scripts in one document — for the HTML download, and the report's title for the files'
 * names; a report file under the document's name is refused.
 *
 * Rule: QAP-C16
 */
class ReportBundlesActionsTest {

    private static JsonNode report(String index, Map<String, String> more) {
        Map<String, String> vfs = new LinkedHashMap<>();
        vfs.put("index.html", index);
        vfs.putAll(more);
        ArrayNode datasets = JsonMappers.DEFAULT.createArrayNode();
        datasets.addObject().put("sqlQuery", "SELECT m, amt FROM sales").put("userQuestion", "Sales by month");
        ObjectNode data = JsonMappers.DEFAULT.createObjectNode();
        ObjectNode report = data.putObject("bundle").putObject("report");
        report.put("title", "Monthly sales");
        ObjectNode text = report.putObject("textFields");
        text.put("templateSource", JsonMappers.DEFAULT.valueToTree(vfs).toString());
        text.put("datasetsJson", datasets.toString());
        return data;
    }

    private static Map<String, String> bundle(JsonNode report) {
        Map<String, String> out = new TreeMap<>();
        ReportBundles.read(report).bundle(7L, Map.of("dataset_0", "ep-sales"))
                .forEach((path, bytes) -> out.put(path, new String(bytes, StandardCharsets.UTF_8)));
        return out;
    }

    private static final String INDEX = "<!DOCTYPE html><html><head><title>S</title>"
            + "<script>fetch('/api/datasets/dataset_0');</script></head>"
            + "<body><div onclick=\"show()\">Sales</div></body></html>";

    @Test
    void theActionBarTakesTheLayersCallsBeforeAnyScriptTheAuthorWrote() {
        String page = bundle(report(INDEX, Map.of("ui/draw.js", "draw();"))).get("index.html");

        List<String> order = List.of("report-datasets.js", "_kit/report-compat.js", "_kit/report-layout.js",
                "_kit/report-actions.js", "_kit/vendor/chart.umd.min.js", "_kit/report-kit.js", "report-inline-1.js",
                "ui/draw.js");
        for (int i = 1; i < order.size(); i++) {
            assertThat(page.indexOf("src=\"" + order.get(i - 1) + "\""))
                    .as(order.get(i - 1) + " before " + order.get(i))
                    .isGreaterThanOrEqualTo(0).isLessThan(page.indexOf("src=\"" + order.get(i) + "\""));
        }
    }

    @Test
    void theBundleCarriesTheDocumentAsTheReportScreenReceivedIt() throws IOException {
        Map<String, String> files = bundle(report(INDEX, Map.of("styles.css", "body{margin:0}", "ui/draw.js", "draw();",
                "data/load.js", "load();")));

        String script = files.get(ReportBundles.DOCUMENT_FILE);
        assertThat(script).contains("window." + ReportBundles.DOCUMENT_GLOBAL + " = ");
        String document = JsonMappers.DEFAULT.readValue(
                script.substring(script.indexOf("= ") + 2, script.lastIndexOf(';')), String.class);
        // Inline as the author wrote it: the HTML file runs it in a frame of its own, where inline script is allowed.
        assertThat(document).contains("<script>fetch('/api/datasets/dataset_0');</script>")
                .contains("onclick=\"show()\"")
                .contains("<style data-rid=\"styles.css\">body{margin:0}</style>")
                .doesNotContain("report-compat.js").doesNotContain("report-inline-1.js");
        assertThat(document.indexOf("<style data-rid=\"styles.css\">")).isLessThan(document.indexOf("<script>fetch"));
        assertThat(document.indexOf("<script data-rid=\"data/load.js\">load();</script>"))
                .isGreaterThan(document.indexOf("Sales</div>"))
                .isLessThan(document.indexOf("<script data-rid=\"ui/draw.js\">draw();</script>"));
    }

    @Test
    void theDatasetTableCarriesTheReportsTitle() throws IOException {
        String script = bundle(report(INDEX, Map.of())).get(ReportBundles.DATASETS_FILE);

        JsonNode table = JsonMappers.DEFAULT.readTree(script.substring(script.indexOf('{'), script.lastIndexOf('}') + 1));
        assertThat(table.path("title").asText()).isEqualTo("Monthly sales");
    }

    @Test
    void aReportFileUnderTheDocumentsNameIsRefused() {
        assertThatThrownBy(() -> ReportBundles.read(report("<html></html>", Map.of(ReportBundles.DOCUMENT_FILE, "x"))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining(ReportBundles.DOCUMENT_FILE);
    }
}
