package com.daquv.quviagent.apps;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * invariant — a report document moved into an app's bundle runs the same script in the same order without inline script:
 * each inline script becomes a file loaded in its own place (attributes that only matter for an inline script, such as
 * {@code defer}, dropped), a data block and a loaded script are left as they were, each inline event handler becomes a
 * function attached to the same element (a body's window handler to the window), and what cannot be moved is left as it
 * was and named instead of dropped silently.
 *
 * Rule: QAP-C11
 */
class ReportScriptsTest {

    @Test
    void inlineScriptsBecomeFilesLoadedInTheirOwnPlaceInTheSameOrder() {
        String html = "<html><head><script>var a = 1;</script>"
                + "<script type=\"application/json\" id=\"cfg\">{\"x\":1}</script>"
                + "<script src=\"lib.js\"></script></head>"
                + "<body><p>x</p><SCRIPT defer data-rid=\"k\">draw(a);</SCRIPT><script type=\"module\">import './m.js';</script>"
                + "</body></html>";

        ReportScripts.Moved moved = ReportScripts.move(html);

        assertThat(moved.files()).containsExactly(
                org.assertj.core.api.Assertions.entry("report-inline-1.js", "var a = 1;"),
                org.assertj.core.api.Assertions.entry("report-inline-2.js", "draw(a);"),
                org.assertj.core.api.Assertions.entry("report-inline-3.js", "import './m.js';"));
        assertThat(moved.html()).isEqualTo("<html><head><script src=\"report-inline-1.js\"></script>"
                + "<script type=\"application/json\" id=\"cfg\">{\"x\":1}</script>"
                + "<script src=\"lib.js\"></script></head>"
                + "<body><p>x</p><script data-rid=\"k\" src=\"report-inline-2.js\"></script>"
                + "<script type=\"module\" src=\"report-inline-3.js\"></script></body></html>");
        assertThat(moved.handlers()).isNull();
        assertThat(moved.leftOut()).isEmpty();
    }

    @Test
    void inlineHandlersBecomeFunctionsAttachedToTheSameElement() {
        String html = "<body onload=\"start()\"><button id=\"b\" class='x' onclick=\"pick(&quot;a&quot;); return false\">"
                + "Go</button><img src=\"a.png\" onerror=\"this.hidden=true\"/>"
                + "<textarea oninput=\"count(this)\">onclick=\"not a handler\"</textarea></body>";

        ReportScripts.Moved moved = ReportScripts.move(html);

        assertThat(moved.html()).isEqualTo("<body data-quvi-on=\"1\"><button id=\"b\" class='x' data-quvi-on=\"2\">Go</button>"
                + "<img src=\"a.png\" data-quvi-on=\"3\"/>"
                + "<textarea data-quvi-on=\"4\">onclick=\"not a handler\"</textarea></body>");
        assertThat(moved.handlers())
                .contains("\"1\": [\n      [\"load\", true, function (event) {\nstart()\n")
                .contains("\"2\": [\n      [\"click\", false, function (event) {\npick(\"a\"); return false\n")
                .contains("[\"error\", false, function (event) {\nthis.hidden=true\n")
                .contains("[\"input\", false, function (event) {\ncount(this)\n")
                .contains("event.preventDefault()");
        assertThat(moved.leftOut()).isEmpty();
    }

    @Test
    void whatCannotBeMovedStaysAsItWasAndIsNamed() {
        String html = "<div onclick=\"if (\">x</div><a href=\"javascript:void(0)\" onclick=\"go()\">ok</a>"
                + "<a href=\"javascript:run()\">run</a>";

        ReportScripts.Moved moved = ReportScripts.move(html);

        assertThat(moved.html()).startsWith("<div onclick=\"if (\">x</div>")
                .contains("<a href=\"javascript:void(0)\" data-quvi-on=\"1\">ok</a>");
        assertThat(moved.leftOut()).hasSize(2);
        assertThat(moved.leftOut().get(0)).contains("<div onclick>").contains("does not parse");
        assertThat(moved.leftOut().get(1)).contains("javascript:");
    }

    @Test
    void markupAScriptBuildsWithAHandlerIsNamed() {
        assertThat(ReportScripts.markupHandlerIn("ui/table.js",
                "row.innerHTML = '<td class=\"c\" onclick=\"sort(1)\">' + name + '</td>';")).contains("ui/table.js");
        assertThat(ReportScripts.markupHandlerIn("ui/ok.js",
                "button.onclick = function () { sort(1); }; if (a < b) { el.addEventListener('click', f); }")).isNull();
        assertThat(List.of(ReportScripts.markupHandlerIn("a.js", "el.setAttribute('onclick', 'x()')"))).doesNotContainNull();
    }
}
