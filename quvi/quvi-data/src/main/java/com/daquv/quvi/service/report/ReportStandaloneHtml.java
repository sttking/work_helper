package com.daquv.quvi.service.report;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.SerializableString;
import com.fasterxml.jackson.core.io.CharacterEscapes;
import com.fasterxml.jackson.core.io.SerializedString;
import com.daquv.quvi.i18n.UiLanguage;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.ClassPathResource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 보고서를 <b>파일 하나로 도는</b> HTML 로 조립한다 — 서버도 부모 창도 없이 열린다. web_quvi 의 같은 이름 조립기를 옮겨 온 것이다.
 *
 * <p>화면이 그리는 문서와 다른 것은 데이터의 출처 하나다. 화면은 dataset 을 그릴 때마다 부모에게 물어 받아오지만 파일에는
 * 물을 곳이 없으므로, 받은 응답을 그대로 박는다. 그래서 파일은 조립한 시점의 숫자를 계속 보인다. Chart.js 와 사내 차트 키트도
 * 파일 안에 넣는다 — 받은 사람의 브라우저가 아무것도 불러오지 않고({@code connect-src 'none'}) 어디로도 가지 않는다는 것이 이
 * 파일의 약속이다.
 *
 * <p>보고서는 바깥 문서 안의 {@code sandbox="allow-scripts"} iframe(srcdoc)에서 돈다. 최상위로 열린 문서의 스크립트는 주소 이동
 * ({@code location=}·meta refresh)으로 데이터를 실어 보낼 수 있고 CSP meta 로는 그것을 막지 못한다 — iframe 의 이동은 부모의
 * {@code frame-src} 가 가르므로 보고서를 한 겹 안에 넣는다. 바깥 문서에는 스크립트가 없다.
 * WebRTC 와 DNS 미리 풀기는 어느 CSP 로도 막히지 않아 보고서 앞에 가드(report-webrtc-guard.js)와 meta 를 둔다 — 문턱이지 보장이 아니다.
 *
 * <p>화면에만 필요한 주입(에러 수집·단축키·요소 고르기·배치 읽기·부모와의 다리)은 싣지 않는다 — 받는 사람 쪽에는 들을 상대가 없다.
 */
@Component
public class ReportStandaloneHtml {

    // 서버가 없으니 'self' 는 가리킬 곳이 없어 빼고 inline 만 남긴다.
    private static final String CSP = "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; "
            + "img-src data:; font-src data:; connect-src 'none'";
    private static final String CSP_META = "<meta http-equiv=\"Content-Security-Policy\" content=\"" + CSP + "\">";
    // 함정: srcdoc 문서는 부모의 CSP 를 물려받는다 — 바깥 정책이 보고서 정책보다 좁으면 보고서 스크립트가 돌지 않는다.
    private static final String OUTER_CSP_META = "<meta http-equiv=\"Content-Security-Policy\" content=\"" + CSP
            + "; frame-src about: data: blob:\">";
    // CSP 가 가르지 않는 DNS 미리 풀기(<link rel=dns-prefetch>)를 문서가 끈다 — 호스트 이름에 데이터를 실어 풀게 하는 길이다.
    private static final String DNS_PREFETCH_OFF_META = "<meta http-equiv=\"x-dns-prefetch-control\" content=\"off\">";
    // 고지 띠는 바깥 문서에 선다 — 보고서 문서 안에 넣으면 보고서의 style 이 덮거나 가린다.
    private static final String OUTER_STYLE = "<style>html,body{margin:0;height:100%;overflow:hidden}"
            + "body{display:flex;flex-direction:column}"
            + "iframe{display:block;border:0;width:100%;flex:1;min-height:0}"
            + ".report-notice{flex-shrink:0;padding:6px 8px;font:13px/1.5 sans-serif;color:#555;"
            + "background:#f5f5f5;border-bottom:1px solid #ddd}</style>";
    private static final Pattern TITLE = Pattern.compile("<title\\b[^>]*>(.*?)</title>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    // 보고서가 CDN <script src> 를 박아도 파일 안의 것으로 바꾼다.
    private static final Pattern CHART_JS_TAG = Pattern.compile(
            "<script\\b[^>]*\\bsrc=[\"'][^\"']*/chart(?:\\.umd)?(?:\\.min)?\\.js(?:\\?[^\"']*)?[\"'][^>]*></script>",
            Pattern.CASE_INSENSITIVE);
    // 함정: /<head[^>]*>/ 는 <header> 에도 걸린다(canvas-bridge.js 와 같은 판정).
    private static final Pattern HEAD_OPEN = Pattern.compile("<head(?:\\s[^>]*)?>", Pattern.CASE_INSENSITIVE);
    private static final Pattern HEAD_CLOSE = Pattern.compile("</head>", Pattern.CASE_INSENSITIVE);
    private static final Pattern BODY_OPEN = Pattern.compile("<body\\b[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern LEADING_DOCTYPE = Pattern.compile("^\\s*<!doctype\\b[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern DECLARATIVE_SHADOW = Pattern.compile("shadowrootmode", Pattern.CASE_INSENSITIVE);
    private static final Pattern FILE_NAME_UNSAFE = Pattern.compile("[\\\\/:*?\"<>|]");

    // Map.of 는 JVM 마다 순서가 달라 같은 입력이 다른 파일이 된다 — 순서가 정해진 map 으로 둔다.
    private static final Map<UiLanguage, Map<String, String>> KIT_WORDS = Map.of(
            UiLanguage.EN, words("No data", "Showing the first {0} rows", "Showing the first {0} of {1} rows",
                    "Not totalled: the data is truncated", "Total", "B:1e9,M:1e6,K:1e3"),
            UiLanguage.KO, words("데이터 없음", "앞 {0}행만 표시", "앞 {0}행만 표시 · 전체 {1}행",
                    "잘린 데이터라 합계를 내지 않았습니다", "합계", "조:1e12,억:1e8,만:1e4"));

    private final ObjectMapper objectMapper;
    private final String chartJs;
    private final String reportKit;
    private final String dashboardStyle;
    private final String webrtcGuard;
    /** null 이면 글꼴을 싣지 않는다(손으로 만든 test assembler). */
    private final ReportFontCatalog fonts;

    public ReportStandaloneHtml(ObjectMapper objectMapper) {
        this(objectMapper, null);
    }

    @Autowired
    public ReportStandaloneHtml(ObjectMapper objectMapper, ReportFontCatalog fonts) {
        this.objectMapper = objectMapper;
        this.fonts = fonts;
        this.chartJs = classpathText("report-html/chart.umd.min.js");
        // 화면의 보고서 iframe 이 Chart.js 옆에 싣는 사내 차트 키트 — 파일에서도 같은 차트가 서야 한다.
        this.reportKit = "<script>" + classpathText("report-html/report-kit.js") + "</script>";
        this.dashboardStyle = "<style data-dashboard-override>"
                + classpathText("report-html/report-dashboard.css") + "</style>";
        // 화면의 보고서 iframe 이 싣는 것과 같은 파일이다 — 파일로 나가도 WebRTC 의 문턱이 같다.
        this.webrtcGuard = "<script>" + classpathText("report-html/report-webrtc-guard.js") + "</script>";
    }

    /**
     * @param html     화면이 받는 보고서 문서(quvi-data 가 VFS 를 한 문서로 합친 것)
     * @param notices  화면 상단에 서는 고지 문장 그대로(Masking·공유·권한). null 이면 없는 것이다
     * @param datasets dataset 번호(문자열) → {@code /api/datasets/dataset_N} 의 응답 본문. 없는 번호는 404 로 답한다.
     * @param language 키트의 문구(없음·잘림·합계·단위)를 쓸 화면 언어
     */
    public String assemble(String html, List<String> notices, Map<String, ?> datasets, UiLanguage language) {
        String[] around = around(html, language);
        return outerHead(html, notices) + srcdocEscaped(around[0] + jsonForScript(datasets) + around[1]) + OUTER_TAIL;
    }

    // 문서를 dataset JSON 이 들어갈 자리의 앞과 뒤로 — 그 자리는 이 호출만 아는 표식으로 잡는다(보고서 문서가 쓸 수 없는 값).
    private String[] around(String html, UiLanguage language) {
        String slot = "\u0000" + UUID.randomUUID() + "\u0000";
        // 선언형 shadow root 는 파서가 만들어 가드가 그 안을 못 본다 — 평범한 template 으로 둔다(canvas-iframe.js 와 같다).
        String out = inlineChartJs(DECLARATIVE_SHADOW.matcher(html).replaceAll("data-shadowrootmode"));
        // 문서가 끼운 데이터 스크립트보다 앞 — 그 스크립트는 window.quvi 에 더해 쓴다.
        out = injectAtHeadStart(out, kitWords(language) + reportKit);
        // 받는 사람에게는 배포 글꼴이 없다 — 문서가 부른 것만 파일 안에. head 앞쪽이라 보고서 style 보다 먼저 선다.
        String fontFaces = fonts == null ? "" : fonts.facesFor(html);
        if (!fontFaces.isEmpty()) {
            out = injectAtHeadStart(out, "<style data-report-fonts>" + fontFaces + "</style>");
        }
        out = injectBeforeReportScripts(out, datasetScript(slot));
        out = injectBeforeReportScripts(out, dashboardStyle);
        // 보고서가 쓴 어떤 script 보다 먼저, 정책 바로 뒤에.
        out = injectAtDocumentStart(out, DNS_PREFETCH_OFF_META);
        out = injectAtDocumentStart(out, webrtcGuard);
        // 마지막에 — 뒤의 주입이 문서 맨 앞으로 가면 그것이 정책보다 앞선다.
        out = injectAtDocumentStart(out, CSP_META);
        int at = out.indexOf(slot);
        return new String[]{out.substring(0, at), out.substring(at + slot.length())};
    }

    private static final String OUTER_TAIL = "'></iframe></body></html>";

    // 탭에 보일 제목만 보고서에서 가져온다 — < 를 바꿔 두면 바깥 문서에 표시가 생기지 않는다.
    private static String outerHead(String html, List<String> notices) {
        Matcher title = TITLE.matcher(html);
        String text = title.find() ? title.group(1).replace("<", "&lt;") : "";
        return "<!DOCTYPE html><html><head><meta charset=\"utf-8\">" + DNS_PREFETCH_OFF_META + OUTER_CSP_META + "<title>" + text + "</title>"
                + OUTER_STYLE + "</head><body>" + noticeBand(notices) + "<iframe sandbox=\"allow-scripts\" srcdoc='";
    }

    // 화면의 고지 줄과 같이 문장을 이어 한 줄로 — 고지는 서버 문장 그대로이고 표시로 읽히지 않게 바꿔 적는다.
    private static String noticeBand(List<String> notices) {
        if (notices == null) {
            return "";
        }
        String text = String.join(" ", notices.stream().filter(n -> n != null && !n.isBlank()).toList());
        if (text.isEmpty()) {
            return "";
        }
        return "<div class=\"report-notice\" role=\"note\">"
                + text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;") + "</div>";
    }

    // 작은따옴표 속성 값 — 문서에 흔한 " 는 그대로 두고 & 와 ' 만 바꾼다(큰따옴표로 감싸면 JSON 의 " 마다 6글자가 된다).
    private static String srcdocEscaped(String s) {
        return s.replace("&", "&amp;").replace("'", "&#39;");
    }

    /** 보고서 제목에서 파일 이름을 — 운영체제마다 막는 글자의 합집합을 뗀다. 비면 {@code fallback}. */
    public static String fileName(String title, String fallback) {
        String stem = title == null ? "" : FILE_NAME_UNSAFE.matcher(title).replaceAll("_").replaceAll("\\s+", " ").trim();
        if (stem.length() > 80) {
            stem = stem.substring(0, 80);
        }
        return (stem.isEmpty() ? fallback : stem) + ".html";
    }

    private static Map<String, String> words(String empty, String truncated, String truncatedOf, String noTotal,
                                              String total, String units) {
        Map<String, String> words = new LinkedHashMap<>();
        words.put("empty", empty);
        words.put("truncated", truncated);
        words.put("truncatedOf", truncatedOf);
        words.put("noTotal", noTotal);
        words.put("total", total);
        words.put("units", units);
        return words;
    }

    // 키트의 문구는 화면 언어로 파일 안에 싣는다 — 파일에는 I18n 이 없다. web_quvi 의 chat_report.kit.* 와 같은 문구다.
    private String kitWords(UiLanguage language) {
        return "<script>window.__qvKitWords=" + jsonForScript(KIT_WORDS.get(language)) + ";</script>";
    }

    private String inlineChartJs(String html) {
        String inline = "<script>" + chartJs + "</script>";
        Matcher m = CHART_JS_TAG.matcher(html);
        if (m.find()) {
            return m.replaceAll(Matcher.quoteReplacement(inline));
        }
        return injectAtHeadStart(html, inline);
    }

    // 보고서의 위임 shim(window.fetch 를 부모에게 넘기는 것)보다 뒤, 보고서의 data/ui 스크립트(</body> 직전)보다 앞 —
    // 그 사이가 이 덮개가 이기면서도 제때인 유일한 자리다. head 앞쪽에 넣으면 shim 이 도로 덮어쓴다.
    private static String injectBeforeReportScripts(String html, String snippet) {
        Matcher close = HEAD_CLOSE.matcher(html);
        if (close.find()) {
            return html.substring(0, close.start()) + snippet + html.substring(close.start());
        }
        Matcher body = BODY_OPEN.matcher(html);
        if (body.find()) {
            return html.substring(0, body.end()) + snippet + html.substring(body.end());
        }
        return snippet + html;
    }

    // 보고서가 쓴 어떤 표시보다 먼저(canvas-bridge.js 와 같은 판정). head 뒤면 head 앞의 script 가 정책보다 먼저 돌고, 주석 속
    // `<head>` 를 잡으면 정책이 주석에 갇힌다. <!DOCTYPE> 만 건너뛴다 — 그 앞에 무엇이든 서면 quirks mode 가 된다.
    private static String injectAtDocumentStart(String html, String snippet) {
        Matcher doctype = LEADING_DOCTYPE.matcher(html);
        if (doctype.find()) {
            return html.substring(0, doctype.end()) + snippet + html.substring(doctype.end());
        }
        return snippet + html;
    }

    private static String injectAtHeadStart(String html, String snippet) {
        Matcher open = HEAD_OPEN.matcher(html);
        if (open.find()) {
            return html.substring(0, open.end()) + snippet + html.substring(open.end());
        }
        return snippet + html;
    }

    // 보고서가 부르는 `/api/datasets/dataset_N` 을 박아 둔 값으로 답한다 — 화면의 위임 shim 과 같은 URL 계약이다.
    // 값을 실은 요청(`?이름=값`)도 그 dataset 의 박아 둔 값으로 답한다: 파일에는 돌 곳이 없고, 박아 둔 것은 화면이 마지막으로
    // 받은 행이다. 거절하면 화면에서 값을 고른 채 내려받은 차트가 파일에서 비어 보인다.
    private static String datasetScript(String datasetsJson) {
        return "<script>(function(){\n"
                + "var DATA=" + datasetsJson + ";\n"
                + "window.fetch=function(input){\n"
                + "  var url=typeof input==='string'?input:(input&&input.url);\n"
                + "  var m=url&&url.match(/^\\/api\\/datasets\\/dataset_(\\d+)(?:\\?.*)?$/);\n"
                + "  if(!m)return Promise.reject(new TypeError('Network request blocked: '+url));\n"
                + "  var body=DATA[m[1]];\n"
                + "  var status=body?200:404;\n"
                + "  if(!body)body={error:'dataset not bundled'};\n"
                + "  return Promise.resolve(new Response(JSON.stringify(body),"
                + "{status:status,headers:{'Content-Type':'application/json'}}));\n"
                + "};\n"
                + "})();</script>\n";
    }

    private String jsonForScript(Map<String, ?> value) {
        try {
            return objectMapper.writer().with(ScriptSafeEscapes.INSTANCE).writeValueAsString(value == null ? Map.of() : value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    // `</script>` 로 문서가 끊기거나 U+2028/9 가 줄바꿈으로 읽히는 것을 막는다 — 전부 JSON 문자열 안이라 같은 값으로 읽힌다.
    private static final class ScriptSafeEscapes extends CharacterEscapes {
        static final ScriptSafeEscapes INSTANCE = new ScriptSafeEscapes();
        private static final SerializedString LT = new SerializedString("\\u003c");
        private static final SerializedString LS = new SerializedString("\\u2028");
        private static final SerializedString PS = new SerializedString("\\u2029");
        private final int[] ascii;

        private ScriptSafeEscapes() {
            ascii = standardAsciiEscapesForJSON();
            ascii['<'] = ESCAPE_CUSTOM;
        }

        @Override
        public int[] getEscapeCodesForAscii() {
            return ascii;
        }

        @Override
        public SerializableString getEscapeSequence(int ch) {
            return switch (ch) {
                case '<' -> LT;
                case 0x2028 -> LS;
                case 0x2029 -> PS;
                default -> null;
            };
        }
    }

    private static String classpathText(String path) {
        try {
            return new ClassPathResource(path).getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("보고서 HTML 조립 자원을 읽지 못했다: " + path, e);
        }
    }
}
