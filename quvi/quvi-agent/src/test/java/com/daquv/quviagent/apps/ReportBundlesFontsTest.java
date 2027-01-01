package com.daquv.quviagent.apps;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * invariant — a moved report that names a font the product ships (under a license that lets it travel) gets that font's
 * stylesheet in its page, and no font file goes into the bundle, which holds text only; a font the report names that the product
 * does not ship is said in the result as left out, while a font every system has, or a generic name, is not a loss and says
 * nothing; the shared stylesheet declares exactly the families the move treats as shipped.
 *
 * Rule: QAP-C14
 */
class ReportBundlesFontsTest {

    private static JsonNode report(String index, Map<String, String> more) {
        Map<String, String> vfs = new LinkedHashMap<>();
        vfs.put("index.html", index);
        vfs.putAll(more);
        ObjectNode data = JsonMappers.DEFAULT.createObjectNode();
        ObjectNode report = data.putObject("bundle").putObject("report");
        report.put("title", "Fonts");
        report.putObject("textFields").put("templateSource", JsonMappers.DEFAULT.valueToTree(vfs).toString());
        return data;
    }

    private static String page(String css) {
        return "<!DOCTYPE html><html><head><style>" + css + "</style></head><body><div id=\"c\"></div></body></html>";
    }

    private static Map<String, String> bundle(ReportBundles.Source source) {
        Map<String, String> out = new TreeMap<>();
        source.bundle(7L, Map.of()).forEach((path, bytes) -> out.put(path, new String(bytes, StandardCharsets.UTF_8)));
        return out;
    }

    private static final String FONTS_LINK = "<link rel=\"stylesheet\" href=\"_kit/report-fonts.css\">";

    @Test
    void aShippedFontTheReportNamesGetsItsStylesheet_inTheOrderOfTheList_andNothingIsLeftOut() {
        ReportBundles.Source source = ReportBundles.read(report(page(
                "body{font-family:Pretendard,-apple-system,'Apple SD Gothic Neo','Malgun Gothic',sans-serif}"
                        + "code{font-family:\"JetBrains Mono\",Consolas,monospace}"), Map.of("styles.css", "h1{color:red}")));

        String index = bundle(source).get("index.html");

        assertThat(source.leftOut()).isEmpty();
        assertThat(index).contains(FONTS_LINK);
        assertThat(index.indexOf(FONTS_LINK)).as("before the report's own stylesheet")
                .isLessThan(index.indexOf("<link rel=\"stylesheet\" href=\"styles.css\">"));
    }

    @Test
    void aFontTheProductDoesNotShipIsSaidAsLeftOut_onceWhateverTheCaseOrWhereItIsNamed() {
        ReportBundles.Source source = ReportBundles.read(report(
                page("body{font-family:'Acme Sans',Pretendard,sans-serif} .n{font-family:ACME SANS}"
                        + ".t{font-family:var(--font-body)}"),
                Map.of("ui/draw.js", "el.style = \"font-family: 'Other Face', Arial\";")));

        assertThat(source.leftOut()).hasSize(2);
        assertThat(source.leftOut().get(0)).startsWith("font Acme Sans is not one the product ships");
        assertThat(source.leftOut().get(1)).startsWith("font Other Face is not one the product ships");
        assertThat(bundle(source).get("index.html")).as("Pretendard is named too").contains(FONTS_LINK);
    }

    @Test
    void aReportThatNamesOnlySystemFontsOrNoneGetsNoStylesheetAndNoLine() {
        for (String css : new String[] {"body{font-family:'Malgun Gothic',Arial,sans-serif;font-size:13px}",
                "body{font-family:system-ui,-apple-system,BlinkMacSystemFont,'Segoe UI',Helvetica}", "body{margin:0}"}) {
            ReportBundles.Source source = ReportBundles.read(report(page(css), Map.of()));

            assertThat(source.leftOut()).as(css).isEmpty();
            assertThat(bundle(source).get("index.html")).as(css).doesNotContain("report-fonts.css");
        }
    }

    @Test
    void noFontFileGoesIntoTheBundle() {
        Map<String, String> files = bundle(ReportBundles.read(report(page("body{font-family:Pretendard}"), Map.of())));

        assertThat(files.keySet()).noneMatch(path -> path.matches("(?i).*\\.(woff2?|ttf|otf|eot)$"));
        assertThat(files).containsKey("_kit/report-fonts.css");
        assertThat(files.get("_kit/report-fonts.css")).contains("../_fonts/pretendard/PretendardVariable.woff2");
    }

    // Not a loss only because the product carries the family: the stylesheet and the move's list say the same names.
    @Test
    void theSharedStylesheetDeclaresExactlyTheFamiliesTheMoveTreatsAsShipped() {
        String css = new String(AppKit.files().get("report-fonts.css"), StandardCharsets.UTF_8);
        Set<String> declared = new LinkedHashSet<>();
        Matcher family = Pattern.compile("font-family:\\s*'([^']+)'").matcher(css);
        while (family.find()) {
            declared.add(family.group(1).toLowerCase(Locale.ROOT));
        }

        assertThat(declared).isEqualTo(ReportBundles.SHIPPED_FONTS);
    }
}
