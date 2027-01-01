package com.daquv.quviagent.apps;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * invariant — a Canvas draft saved as an app speaks to its host and runs under the app's script policy: the host file
 * stands before the draft's own scripts, every inline script and handler is a file, and saving a draft opened from a saved app
 * adds nothing twice. The chart kit the Canvas put in the draft is in the app too, ahead of the draft's own scripts.
 *
 * Rule: QAP-I15, CR-I31
 */
class DraftBundlesTest {

    private static final String CHART_TAGS = "<script src=\"_kit/vendor/chart.umd.min.js\"></script>\n"
            + "<script src=\"_kit/report-kit-words.js\"></script>\n<script src=\"_kit/report-kit.js\"></script>";

    private static Map<String, byte[]> draft(String html) {
        Map<String, byte[]> files = new LinkedHashMap<>();
        files.put("index.html", html.getBytes(StandardCharsets.UTF_8));
        return files;
    }

    private static String text(Map<String, byte[]> files, String path) {
        return new String(files.get(path), StandardCharsets.UTF_8);
    }

    @Test
    void theHostFileStandsFirstInTheHeadAndInlineScriptBecomesAFileInTheSameOrder() {
        Map<String, byte[]> out = DraftBundles.prepare(draft(
                "<!doctype html><html><head><title>t</title><script>window.a=1;</script></head>"
                        + "<body><p>x</p><script>draw();</script></body></html>"));

        String html = text(out, "index.html");
        assertThat(html).contains("<head>\n<script src=\"_kit/draft-host.js\"></script>\n" + CHART_TAGS + "<title>");
        assertThat(html).doesNotContain("window.a=1").doesNotContain("draw()");
        assertThat(html.indexOf("report-inline-1.js")).isLessThan(html.indexOf("report-inline-2.js"));
        assertThat(text(out, "report-inline-1.js")).isEqualTo("window.a=1;");
        assertThat(text(out, "report-inline-2.js")).isEqualTo("draw();");
        assertThat(out).containsKeys("_kit/draft-host.js", "_kit/vendor/chart.umd.min.js", "_kit/report-kit-words.js",
                "_kit/report-kit.js");
    }

    @Test
    void aDraftSavedBeforeTheKitWasCarriedGetsItBehindItsHostFileOnTheNextSave() {
        String html = text(DraftBundles.prepare(draft("<html><head>\n<script src=\"_kit/draft-host.js\"></script>"
                + "<title>t</title></head><body></body></html>")), "index.html");

        assertThat(html).isEqualTo("<html><head>\n<script src=\"_kit/draft-host.js\"></script>\n" + CHART_TAGS
                + "<title>t</title></head><body></body></html>");
    }

    @Test
    void theHostFileTellsTheHostTheHandshakeAndThePageHeight() {
        String host = text(DraftBundles.prepare(draft("<html><head></head><body></body></html>")), "_kit/draft-host.js");

        assertThat(host).contains("qp-port").contains("ui/initialize").contains("ui/notifications/size-changed")
                .contains("ResizeObserver");
        assertThat(host).doesNotContain("http://").doesNotContain("https://");
    }

    @Test
    void aPageWithoutAHeadKeepsItsDoctypeFirst() {
        String html = text(DraftBundles.prepare(draft("<!DOCTYPE html><body><p>x</p></body>")), "index.html");

        assertThat(html).startsWith("<!DOCTYPE html>");
        assertThat(html).contains("<script src=\"_kit/draft-host.js\"></script>");
    }

    @Test
    void anEventHandlerAttributeBecomesAFunctionAttachedAtTheBodyEnd() {
        Map<String, byte[]> out = DraftBundles.prepare(draft(
                "<html><head></head><body><button onclick=\"go()\">go</button></body></html>"));

        String html = text(out, "index.html");
        assertThat(html).doesNotContain("onclick");
        assertThat(html.indexOf("report-handlers.js")).isGreaterThan(html.indexOf("<button"));
        assertThat(text(out, "report-handlers.js")).contains("go()");
    }

    @Test
    void savingADraftOpenedFromASavedAppAddsNothingTwice() {
        Map<String, byte[]> once = DraftBundles.prepare(draft(
                "<html><head></head><body><button onclick=\"go()\">go</button><script>draw();</script></body></html>"));
        Map<String, byte[]> twice = DraftBundles.prepare(once);

        assertThat(text(twice, "index.html")).isEqualTo(text(once, "index.html"));
        assertThat(twice.keySet()).containsExactlyInAnyOrderElementsOf(once.keySet());
    }

    // 2026-12-29 (#13026): the host file took the one port, and the compatibility layer waited for an answer for ever.
    @Test
    void aPageThatLoadsItsOwnHandshakeGetsNoHostFileAndLosesTheOneAnEarlierSaveAdded() {
        String page = "<html><head>\n<script src=\"_kit/report-compat.js\"></script>"
                + "<script src=\"_kit/vendor/chart.umd.min.js\"></script><script src=\"_kit/report-kit.js\"></script>"
                + "</head><body></body></html>";
        Map<String, byte[]> files = draft(page);
        AppKit.files().forEach((path, bytes) -> files.put("_kit/" + path, bytes));

        assertThat(text(DraftBundles.prepare(files), "index.html")).isEqualTo(page);

        files.put("index.html", page.replace("<head>", "<head>\n<script src=\"_kit/draft-host.js\"></script>")
                .getBytes(StandardCharsets.UTF_8));
        assertThat(text(DraftBundles.prepare(files), "index.html")).isEqualTo(page);
    }

    @Test
    void aHandshakeFileThePageDoesNotLoadStillLeavesItTheHostFile() {
        Map<String, byte[]> files = draft("<html><head></head><body></body></html>");
        AppKit.files().forEach((path, bytes) -> files.put("_kit/" + path, bytes));

        assertThat(text(DraftBundles.prepare(files), "index.html")).contains("<script src=\"_kit/draft-host.js\"></script>");
    }

    @Test
    void aScriptAddedToASavedDraftNeverTakesTheNameOfAnEarlierMovedOne() {
        Map<String, byte[]> once = DraftBundles.prepare(draft("<html><head></head><body><script>first();</script></body></html>"));
        Map<String, byte[]> files = new LinkedHashMap<>(once);
        files.put("index.html", (text(once, "index.html") + "<script>second();</script>").getBytes(StandardCharsets.UTF_8));

        Map<String, byte[]> twice = DraftBundles.prepare(files);

        assertThat(text(twice, "report-inline-1.js")).isEqualTo("first();");
        assertThat(text(twice, "report-inline-2.js")).isEqualTo("second();");
    }

    @Test
    void whatTheMoveCannotCarryIsRefusedWithTheReason() {
        assertThatThrownBy(() -> DraftBundles.prepare(draft(
                "<html><head></head><body><a href=\"javascript:run()\">x</a></body></html>")))
                .isInstanceOf(AppRejectedException.class).hasMessageContaining("javascript:");
    }

    @Test
    void aTypedScriptThatIsNotJavascriptStaysWhereItIs() {
        String html = text(DraftBundles.prepare(draft(
                "<html><head></head><body><script type=\"application/json\">{\"a\":1}</script></body></html>")), "index.html");

        assertThat(html).contains("{\"a\":1}");
    }
}
