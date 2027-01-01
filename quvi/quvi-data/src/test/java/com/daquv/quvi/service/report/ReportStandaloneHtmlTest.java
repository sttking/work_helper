package com.daquv.quvi.service.report;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ClassPathResource;

import com.daquv.quvi.i18n.UiLanguage;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — 조립한 HTML 은 파일 하나로 돈다. 바깥을 부르지 않고(Chart.js 와 사내 차트 키트가 파일 안에 — 키트는
 *          문서가 끼운 데이터 스크립트보다 앞에, connect-src 'none'),
 *          보고서는 스크립트 없는 바깥 문서의 sandbox iframe 안에서 돌아 주소로 이동하지 못하며(frame-src),
 *          WebRTC 가드가 정책 바로 뒤·보고서 스크립트 앞에 서고 DNS 미리 풀기는 문서가 끄며 선언형 shadow root 는 평범한 template 이 되며,
 *          보고서가 dataset 을 부르면 박아 둔 값으로 답하며, 그 덮개는 보고서의 위임 shim 뒤·보고서 스크립트 앞에 선다.
 *          박은 값의 {@code </script>} 는 문서를 끊지 못한다. 화면 상단의 고지는 바깥 문서에 글로 선다.
 *
 * Rule: CR-C35, CR-I6, CR-I31
 */
class ReportStandaloneHtmlTest {

    private final ReportStandaloneHtml assembler = new ReportStandaloneHtml(new ObjectMapper());

    private static final String REPORT = "<!DOCTYPE html><html><head><title>t</title>"
            + "<script src=\"/shared-js/vendor/chart.umd.min.js\"></script><script>/*shim*/</script></head>"
            + "<body><div id=app></div><script>/*report*/</script></body></html>";

    private String assemble(String report, List<String> notices, Map<String, ?> datasets) {
        return assembler.assemble(report, notices, datasets, UiLanguage.EN);
    }

    @Test
    void theFileCallsNothingOutside() {
        String doc = inner(assemble(REPORT, List.of(), Map.of()));

        assertThat(doc).doesNotContain("src=\"/shared-js/vendor/chart.umd.min.js\"");
        assertThat(doc).contains("Chart");
        assertThat(doc).contains("connect-src 'none'");
        assertThat(doc.indexOf("Content-Security-Policy")).isLessThan(doc.indexOf("<title>"));
    }

    @Test
    void datasetsAreAnsweredFromTheFile_betweenTheShimAndTheReportScripts() {
        String doc = inner(assemble(REPORT, List.of(), Map.of("0", Map.of("data", List.of(Map.of("a", 1))))));

        int shim = doc.indexOf("/*shim*/");
        int bundle = doc.indexOf("var DATA=");
        int report = doc.indexOf("/*report*/");
        assertThat(shim).isLessThan(bundle);
        assertThat(bundle).isLessThan(report);
        assertThat(doc).contains("var DATA={\"0\":{\"data\":[{\"a\":1}]}}");
        assertThat(doc).contains("data-dashboard-override");
    }

    @Test
    void deploymentFontsTheReportCallsTravelInTheFile_beforeTheReportStyles(@TempDir Path dir) throws IOException {
        Files.write(dir.resolve("KRA-Bold.woff2"), new byte[] {1, 2, 3});
        ReportStandaloneHtml withFonts = new ReportStandaloneHtml(new ObjectMapper(), new ReportFontCatalog(dir.toString()));
        String report = REPORT.replace("<title>t</title>", "<title>t</title><style>h1{font-family:\"KRA\"}</style>");

        String doc = inner(withFonts.assemble(report, List.of(), Map.of(), UiLanguage.EN));

        assertThat(doc).contains("font-family:'KRA'").contains("data:font/woff2;base64,");
        assertThat(doc.indexOf("data-report-fonts")).isLessThan(doc.indexOf("h1{font-family:\"KRA\"}"));
        assertThat(withFonts.assemble(REPORT, List.of(), Map.of(), UiLanguage.EN)).doesNotContain("data-report-fonts");
    }

    @Test
    void aValueContainingScriptCloseCannotEndTheDocument() {
        String doc = assemble(REPORT, List.of(), Map.of("0", Map.of("label", "</script><script>alert(1)")));

        assertThat(doc).doesNotContain("</script><script>alert(1)");
        assertThat(doc).contains("\\u003c/script>\\u003cscript>alert(1)");
    }

    @Test
    void theLineSeparatorsOfAValueCannotBreakTheScript() {
        String doc = assemble(REPORT, List.of(), Map.of("0", Map.of("label", "a\u2028b\u2029c")));

        assertThat(doc).doesNotContain("\u2028").doesNotContain("\u2029");
        assertThat(inner(doc)).contains("a\\u2028b\\u2029c");
    }

    @Test
    void aReportWithoutHeadButWithHeaderStillGetsThePolicyFirst() {
        String doc = inner(assemble("<html><body><header>h</header><script>/*report*/</script></body></html>",
                List.of(), Map.of()));

        assertThat(doc).startsWith("<meta http-equiv=\"Content-Security-Policy\"");
        assertThat(doc.indexOf("var DATA=")).isLessThan(doc.indexOf("<header>"));
    }

    // LLM 이 쓴 문서가 head 앞에 script 를 두거나 주석 안에 <head> 를 써도, 정책은 보고서가 쓴 어떤 표시보다 앞선다.
    @Test
    void thePolicyPrecedesEveryScriptAndCommentTheReportWrote() {
        for (String report : List.of(
                "<html><!-- <head> --><head></head><body><script>x()</script></body></html>",
                "<html><script>a()</script><head></head><body><script>b()</script></body></html>")) {
            String doc = inner(assemble(report, List.of(), Map.of("0", Map.of("data", List.of()))));

            int policy = doc.indexOf("Content-Security-Policy");
            assertThat(policy).as(report).isGreaterThanOrEqualTo(0);
            assertThat(doc.indexOf("<script")).as(report).isGreaterThan(policy);
            assertThat(doc.indexOf("<!--") < 0 || doc.indexOf("<!--") > policy).as(report).isTrue();
        }
    }

    @Test
    void theDoctypeStaysFirstSoTheFileRendersInStandardsMode() {
        assertThat(assemble(REPORT, List.of(), Map.of())).startsWith("<!DOCTYPE html>");
        assertThat(inner(assemble(REPORT, List.of(), Map.of())))
                .startsWith("<!DOCTYPE html><meta http-equiv=\"Content-Security-Policy\"");
    }

    @Test
    void theReportRunsInASandboxedFrameOfAScriptlessPageThatForbidsNavigation() {
        String doc = assemble(REPORT, List.of(), Map.of());
        String outer = doc.substring(0, doc.indexOf("srcdoc='")) + doc.substring(doc.lastIndexOf("'></iframe>"));

        assertThat(outer).doesNotContainIgnoringCase("<script");
        assertThat(outer).contains("frame-src about: data: blob:").contains("<title>t</title>");
        assertThat(outer).contains("<iframe sandbox=\"allow-scripts\" ");
        // srcdoc 는 부모 정책을 물려받는다 — 바깥이 보고서 스크립트를 막으면 파일이 빈 화면이 된다.
        assertThat(outer).contains("script-src 'unsafe-inline'");
    }

    @Test
    void dnsPrefetchIsSwitchedOffInTheReportAndTheOuterPage_beforeAnyScriptTheReportWrote() {
        String meta = "<meta http-equiv=\"x-dns-prefetch-control\" content=\"off\">";
        String doc = assemble("<html><script>a()</script><head></head><body></body></html>", List.of(), Map.of());

        assertThat(doc.indexOf(meta)).isLessThan(doc.indexOf("<title>"));
        String inner = inner(doc);
        assertThat(inner).contains(meta);
        assertThat(inner.indexOf(meta)).isLessThan(inner.indexOf("a()"));
    }

    @Test
    void aValueWithQuotesStaysInsideTheFrame() {
        Map<String, Object> datasets = Map.of("0", Map.of("label", "a'></iframe><script>x()</script>&amp;"));
        String doc = assemble(REPORT, List.of(), datasets);

        assertThat(doc.indexOf("'></iframe>")).isEqualTo(doc.lastIndexOf("'></iframe>"));
        assertThat(inner(doc)).contains("a'>\\u003c/iframe>\\u003cscript>x()\\u003c/script>&amp;");
    }

    @Test
    void theWebrtcGuardStandsRightAfterThePolicy_beforeAnyScriptTheReportWrote() throws IOException {
        String guard = "<script>" + new ClassPathResource("report-html/report-webrtc-guard.js")
                .getContentAsString(StandardCharsets.UTF_8) + "</script>";
        String doc = inner(assemble(
                "<html><script>a()</script><head></head><body><script>b()</script></body></html>", List.of(), Map.of()));

        int policyEnd = doc.indexOf('>', doc.indexOf("Content-Security-Policy")) + 1;
        assertThat(doc.substring(policyEnd)).startsWith(guard);
        assertThat(doc.indexOf("a()")).isGreaterThan(policyEnd + guard.length() - 1);
    }

    @Test
    void aDeclarativeShadowRootInTheReportBecomesAPlainTemplate() {
        String doc = inner(assemble(
                "<html><body><div><template shadowRootMode=\"closed\"><p>x</p></template></div></body></html>",
                List.of(), Map.of()));

        assertThat(doc).contains("data-shadowrootmode=\"closed\"").doesNotContainPattern("\\sshadowrootmode=");
    }

    // 화면 상단의 고지가 파일에도 선다 — 받은 사람이 *** 컬럼을 까닭 없이 보지 않게. 문장은 바깥 문서의 글이지 표시가 아니다.
    @Test
    void theNoticesTheScreenShowsStandAboveTheReport_asTextOfTheScriptlessPage() {
        List<String> notices = List.of("※ Masking <b>", "※ 공유 & 권한");
        String doc = assemble(REPORT, notices, Map.of());
        String outer = doc.substring(0, doc.indexOf("srcdoc='"));

        assertThat(outer).contains("role=\"note\">※ Masking &lt;b&gt; ※ 공유 &amp; 권한</div><iframe ");
        assertThat(outer).doesNotContain("<b>");
        assertThat(assemble(REPORT, List.of(), Map.of())).doesNotContain("role=\"note\"");
        assertThat(assemble(REPORT, null, Map.of())).doesNotContain("role=\"note\"");
    }

    @Test
    void fileNamesDropCharactersNoSystemAccepts() {
        assertThat(ReportStandaloneHtml.fileName("매출/지역: 1*2?", "report")).isEqualTo("매출_지역_ 1_2_.html");
        assertThat(ReportStandaloneHtml.fileName("  ", "report")).isEqualTo("report.html");
        assertThat(ReportStandaloneHtml.fileName(null, "report")).isEqualTo("report.html");
    }

    // 브라우저가 srcdoc 속성 값을 읽는 그대로 — 감싼 문서의 안쪽이 화면이 그리는 보고서 문서다.
    @Test
    void theReportKitTravelsInTheFile_beforeTheDataTheDocumentEmbedded() throws IOException {
        String kit = "<script>" + new ClassPathResource("report-html/report-kit.js")
                .getContentAsString(StandardCharsets.UTF_8) + "</script>";
        String doc = inner(assemble("<html><head><script>window.quvi=Object.assign(window.quvi||{},"
                + "{endpoints:{}});</script></head><body></body></html>", List.of(), Map.of()));

        assertThat(doc).contains(kit);
        assertThat(doc.indexOf(kit)).isLessThan(doc.indexOf("{endpoints:{}}"));
    }

    // 키트의 문구는 보내는 쪽이 고른 언어로 파일 안에 실린다 — 파일에는 문구를 찾을 곳이 없다.
    @Test
    void theKitWordsComeInTheLanguageAsked() {
        String en = inner(assembler.assemble(REPORT, List.of(), Map.of(), UiLanguage.EN));
        String ko = inner(assembler.assemble(REPORT, List.of(), Map.of(), UiLanguage.KO));

        assertThat(en).contains("window.__qvKitWords={\"empty\":\"No data\"").contains("\"total\":\"Total\"");
        assertThat(ko).contains("window.__qvKitWords={\"empty\":\"데이터 없음\"").contains("\"total\":\"합계\"");
    }

    private static String inner(String doc) {
        int start = doc.indexOf("srcdoc='") + "srcdoc='".length();
        return doc.substring(start, doc.lastIndexOf("'></iframe>")).replace("&#39;", "'").replace("&amp;", "&");
    }
}
