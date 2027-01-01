package com.daquv.quviagent.apps;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.daquv.quviagent.workspace.WorkspaceJsSyntax;

/**
 * 보고서 문서의 inline {@code <script>} 와 inline 이벤트 핸들러({@code on…=})를 번들의 파일로 옮긴다 — 앱 번들은 {@code script-src
 * 'self'} 로 서빙되어 문서 안의 script 글도 핸들러 속성도 돌리지 않는다(보고서는 {@code 'unsafe-inline'} 아래서 돌았다). script 는 제자리의
 * {@code <script src>} 가 되어 같은 순서로 돌고, 핸들러는 한 파일의 함수가 되어 같은 요소에 {@code addEventListener} 로 붙는다.
 *
 * <p>함정: 문서를 HTML 파서로 읽어 다시 쓰지 않는다 — 고객이 쓴 문서의 공백·속성 순서·어긋난 마크업이 바뀐다. 원문을 두고 옮긴 자리만
 * 갈아 끼운다. 그래서 이 스캐너는 브라우저의 파서보다 좁다: 주석·{@code script}·{@code style}·{@code textarea}·{@code title} 의 글은
 * 건너뛰고, 그 밖의 시작 태그에서 속성만 읽는다.
 *
 * <p>함정: 핸들러는 속성일 때와 같지 않다 — 속성의 코드는 요소·form·document 를 거쳐 이름을 찾고, 옮긴 함수는 전역에서 찾는다. 파일은
 * 문서 끝에서 붙으므로 그 전에 이미 일어난 이벤트(먼저 끝난 이미지의 load)는 받지 못한다. 문법이 깨진 핸들러를 한 파일에 넣으면 그 파일의
 * 모든 핸들러가 서지 않으므로, 깨진 것은 옮기지 않고 옮기지 못한 것으로 적는다.
 */
final class ReportScripts {

    static final String INLINE_PREFIX = "report-inline-";
    static final String HANDLERS_FILE = "report-handlers.js";
    static final String HANDLER_ATTRIBUTE = "data-quvi-on";

    /**
     * @param html     옮긴 뒤의 문서
     * @param files    옮겨 낸 script 파일 — 경로 → 글, 문서에 선 순서대로
     * @param handlers 핸들러를 붙이는 파일의 글 — 옮긴 핸들러가 없으면 null
     * @param leftOut  옮기지 못한 것과 그 까닭, 사람에게 보일 한 줄씩
     */
    record Moved(String html, Map<String, String> files, String handlers, List<String> leftOut) {
    }

    private record Attribute(String name, String value, int start, int end) {
    }

    private record Tag(String name, List<Attribute> attributes, int end, boolean selfClosing) {
    }

    private record Handler(int element, String event, boolean window, String code) {
    }

    // 속성이 아니라 script 의 글로 남는 요소 — 그 안의 '<' 는 태그가 아니다.
    private static final Set<String> RAW_TEXT = Set.of("script", "style", "textarea", "title", "xmp", "noembed",
            "noframes", "iframe", "plaintext");
    // 속성으로 둘 때만 뜻이 있어 src 로 옮기면 다른 일을 하는 것 — inline script 의 async·defer 는 무시되지만 src 의 것은 실행 순서를 바꾼다.
    private static final Set<String> DROPPED_ON_MOVE = Set.of("src", "async", "defer", "integrity", "crossorigin", "nonce");
    // <body>·<frameset> 의 이 핸들러는 window 의 것이다(HTML 의 Window-reflecting body element event handler set).
    private static final Set<String> WINDOW_EVENTS = Set.of("afterprint", "beforeprint", "beforeunload", "blur", "error",
            "focus", "hashchange", "languagechange", "load", "message", "messageerror", "offline", "online", "pagehide",
            "pageshow", "popstate", "rejectionhandled", "resize", "scroll", "storage", "unhandledrejection", "unload");
    private static final Set<String> URL_ATTRIBUTES = Set.of("href", "src", "action", "formaction", "xlink:href");

    private static final Pattern HANDLER_NAME = Pattern.compile("on[a-z]+");
    private static final Pattern JS_TYPE = Pattern.compile(
            "(?:text|application)/(?:x-)?(?:java|ecma)script|text/jscript|text/livescript|module", Pattern.CASE_INSENSITIVE);
    private static final Pattern JAVASCRIPT_URL = Pattern.compile("^[\\s\\x00-\\x1f]*javascript:", Pattern.CASE_INSENSITIVE);
    // 아무것도 하지 않는 javascript: 주소(링크를 단추로 쓰는 흔한 꼴) — 앱에서 막혀도 하는 일이 같다.
    private static final Pattern JAVASCRIPT_NOTHING = Pattern.compile(
            "^[\\s\\x00-\\x1f]*javascript:\\s*(?:void\\s*\\(?\\s*0\\s*\\)?)?\\s*;?\\s*$", Pattern.CASE_INSENSITIVE);
    // script 가 글로 짓는 마크업의 핸들러 — innerHTML 로 들어가면 앱에서 돌지 않는다. 문서가 실행 중에 짓는 것이라 옮길 수 없다.
    private static final Pattern MARKUP_HANDLER = Pattern.compile(
            "<[A-Za-z][^<>]*?\\son[a-z]+\\s*=\\s*['\"`\\\\$]|setAttribute\\(\\s*['\"]on[a-z]+['\"]");
    private static final Pattern ENTITY = Pattern.compile("&(#[0-9]{1,7}|#[xX][0-9a-fA-F]{1,6}|[A-Za-z]+);");
    private static final Map<String, String> NAMED = Map.of("amp", "&", "lt", "<", "gt", ">", "quot", "\"", "apos", "'",
            "nbsp", " ");

    private ReportScripts() {
    }

    static Moved move(String html) {
        return move(html, Set.of());
    }

    /** {@code taken}: paths the bundle already holds — a moved script never takes one of them. */
    static Moved move(String html, Set<String> taken) {
        StringBuilder out = new StringBuilder(html.length());
        Map<String, String> files = new LinkedHashMap<>();
        List<Handler> handlers = new ArrayList<>();
        List<String> leftOut = new ArrayList<>();
        int elements = 0;
        int i = 0;
        while (i < html.length()) {
            int lt = html.indexOf('<', i);
            if (lt < 0) {
                out.append(html, i, html.length());
                break;
            }
            out.append(html, i, lt);
            if (html.startsWith("<!--", lt)) {
                int close = html.indexOf("-->", lt + 4);
                int end = close < 0 ? html.length() : close + 3;
                out.append(html, lt, end);
                i = end;
                continue;
            }
            Tag tag = startTag(html, lt);
            if (tag == null) {
                out.append('<');
                i = lt + 1;
                continue;
            }
            String startText = html.substring(lt, tag.end());
            boolean script = tag.name().equals("script");
            String start = startText;
            if (!script) {
                noteJavascriptUrls(tag, leftOut);
                List<Attribute> moved = new ArrayList<>();
                boolean window = tag.name().equals("body") || tag.name().equals("frameset");
                for (Attribute a : tag.attributes()) {
                    if (!HANDLER_NAME.matcher(a.name()).matches()) {
                        continue;
                    }
                    String code = decodeEntities(a.value());
                    List<WorkspaceJsSyntax.Problem> problems = WorkspaceJsSyntax.check("js", functionOf(code));
                    if (!problems.isEmpty()) {
                        leftOut.add("<" + tag.name() + " " + a.name() + "> was not moved: its code does not parse ("
                                + problems.get(0).message() + ")");
                        continue;
                    }
                    String event = a.name().substring(2);
                    handlers.add(new Handler(elements + 1, event, window && WINDOW_EVENTS.contains(event), code));
                    moved.add(a);
                }
                if (!moved.isEmpty()) {
                    elements++;
                    start = withoutAttributes(startText, lt, moved, tag, elements);
                }
            }
            // HTML 은 이 요소들의 '/>' 를 무시한다 — 닫는 태그까지가 글이다.
            if (!RAW_TEXT.contains(tag.name())) {
                out.append(start);
                i = tag.end();
                continue;
            }
            int close = indexOfIgnoreCase(html, "</" + tag.name(), tag.end());
            int contentEnd = close < 0 ? html.length() : close;
            int closeEnd = close < 0 ? html.length() : endOfTag(html, close);
            if (script && isMovableScript(tag) && !html.substring(tag.end(), contentEnd).isBlank()) {
                int number = files.size() + 1;
                while (taken.contains(INLINE_PREFIX + number + ".js") || files.containsKey(INLINE_PREFIX + number + ".js")) {
                    number++;
                }
                String path = INLINE_PREFIX + number + ".js";
                files.put(path, html.substring(tag.end(), contentEnd));
                out.append(scriptTag(startText, tag, lt, path));
            } else {
                out.append(start).append(html, tag.end(), closeEnd);
            }
            i = closeEnd;
        }
        return new Moved(out.toString(), files, handlers.isEmpty() ? null : handlersFile(handlers), leftOut);
    }

    /** script 가 글로 짓는 마크업에 든 핸들러 — 앱에서 돌지 않고 옮길 수도 없다. 있으면 그 까닭 한 줄, 없으면 null. */
    static String markupHandlerIn(String path, String script) {
        Matcher m = MARKUP_HANDLER.matcher(script);
        if (!m.find()) {
            return null;
        }
        return path + " builds markup with an inline event handler (on…=), which an app does not run";
    }

    // 속성의 코드는 함수의 몸이다 — 그 모양으로 읽어야 return 이 문법 오류가 되지 않는다.
    private static String functionOf(String code) {
        return "(function (event) {\n" + code + "\n});";
    }

    private static boolean isMovableScript(Tag tag) {
        for (Attribute a : tag.attributes()) {
            if (a.name().equals("src")) {
                return false;
            }
        }
        String type = attribute(tag, "type");
        if (type == null || type.isBlank()) {
            return true;
        }
        return JS_TYPE.matcher(type.strip()).matches();
    }

    private static String scriptTag(String startText, Tag tag, int tagStart, String path) {
        StringBuilder kept = new StringBuilder("<script");
        for (Attribute a : tag.attributes()) {
            if (!DROPPED_ON_MOVE.contains(a.name())) {
                kept.append(' ').append(startText, a.start() - tagStart, a.end() - tagStart);
            }
        }
        return kept.append(" src=\"").append(path).append("\"></script>").toString();
    }

    private static String withoutAttributes(String startText, int tagStart, List<Attribute> removed, Tag tag, int element) {
        StringBuilder out = new StringBuilder();
        int at = 0;
        for (Attribute a : removed) {
            out.append(startText, at, a.start() - tagStart);
            while (Character.isWhitespace(out.charAt(out.length() - 1))) {
                out.setLength(out.length() - 1);
            }
            at = a.end() - tagStart;
        }
        out.append(startText, at, startText.length());
        // 닫는 '>' (또는 '/>') 앞에 표지를 둔다.
        int close = out.length() - (tag.selfClosing() ? 2 : 1);
        while (close > 0 && Character.isWhitespace(out.charAt(close - 1))) {
            close--;
        }
        out.insert(close, " " + HANDLER_ATTRIBUTE + "=\"" + element + "\"");
        return out.toString();
    }

    private static void noteJavascriptUrls(Tag tag, List<String> leftOut) {
        for (Attribute a : tag.attributes()) {
            String value = a.value() == null ? null : decodeEntities(a.value());
            if (URL_ATTRIBUTES.contains(a.name()) && value != null && JAVASCRIPT_URL.matcher(value).find()
                    && !JAVASCRIPT_NOTHING.matcher(value).matches()) {
                leftOut.add("<" + tag.name() + " " + a.name() + "=\"javascript:…\"> was not moved: an app does not run "
                        + "javascript: addresses");
            }
        }
    }

    private static String handlersFile(List<Handler> handlers) {
        StringBuilder js = new StringBuilder();
        js.append("// The report document's inline event handlers (on…= attributes), which an app does not run, moved to\n")
                .append("// functions attached to the same elements. Made when the report became this app.\n")
                .append("(function () {\n  var handlers = {");
        int element = 0;
        for (Handler h : handlers) {
            if (h.element() != element) {
                js.append(element == 0 ? "" : "],").append("\n    \"").append(h.element()).append("\": [");
                element = h.element();
            } else {
                js.append(',');
            }
            js.append("\n      [\"").append(h.event()).append("\", ").append(h.window()).append(", function (event) {\n")
                    .append(h.code()).append("\n      }]");
        }
        js.append("]\n  };\n")
                .append("  var elements = document.querySelectorAll('[").append(HANDLER_ATTRIBUTE).append("]');\n")
                .append("  for (var i = 0; i < elements.length; i++) {\n")
                .append("    var list = handlers[elements[i].getAttribute('").append(HANDLER_ATTRIBUTE).append("')] || [];\n")
                .append("    for (var j = 0; j < list.length; j++) {\n")
                .append("      attach(list[j][1] ? window : elements[i], list[j][0], list[j][2]);\n")
                .append("    }\n  }\n")
                .append("  function attach(target, type, fn) {\n")
                .append("    target.addEventListener(type, function (event) {\n")
                .append("      if (fn.call(target, event) === false) {\n")
                .append("        event.preventDefault();\n")
                .append("      }\n    });\n  }\n")
                .append("})();\n");
        return js.toString();
    }

    // ===== 시작 태그 읽기 =====

    /** {@code <} 자리에서 시작 태그를 읽는다. 태그가 아니면(닫는 태그·{@code <!DOCTYPE}·글의 '<') null. */
    private static Tag startTag(String s, int lt) {
        int i = lt + 1;
        if (i >= s.length() || !isAsciiLetter(s.charAt(i))) {
            return null;
        }
        int nameStart = i;
        while (i < s.length() && !Character.isWhitespace(s.charAt(i)) && s.charAt(i) != '>' && s.charAt(i) != '/') {
            i++;
        }
        String name = s.substring(nameStart, i).toLowerCase(Locale.ROOT);
        List<Attribute> attributes = new ArrayList<>();
        while (i < s.length()) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c) || c == '/' && (i + 1 >= s.length() || s.charAt(i + 1) != '>')) {
                i++;
                continue;
            }
            if (c == '>') {
                return new Tag(name, attributes, i + 1, false);
            }
            if (c == '/') {
                return new Tag(name, attributes, i + 2, true);
            }
            int start = i;
            while (i < s.length() && !Character.isWhitespace(s.charAt(i)) && s.charAt(i) != '>' && s.charAt(i) != '='
                    && !(s.charAt(i) == '/' && i + 1 < s.length() && s.charAt(i + 1) == '>')) {
                i++;
            }
            String attrName = s.substring(start, i).toLowerCase(Locale.ROOT);
            int afterName = i;
            while (i < s.length() && Character.isWhitespace(s.charAt(i))) {
                i++;
            }
            if (i < s.length() && s.charAt(i) == '=') {
                i++;
                while (i < s.length() && Character.isWhitespace(s.charAt(i))) {
                    i++;
                }
                String value;
                if (i < s.length() && (s.charAt(i) == '"' || s.charAt(i) == '\'')) {
                    int close = s.indexOf(s.charAt(i), i + 1);
                    if (close < 0) {
                        return null;
                    }
                    value = s.substring(i + 1, close);
                    i = close + 1;
                } else {
                    int v = i;
                    while (i < s.length() && !Character.isWhitespace(s.charAt(i)) && s.charAt(i) != '>') {
                        i++;
                    }
                    value = s.substring(v, i);
                }
                attributes.add(new Attribute(attrName, value, start, i));
            } else {
                attributes.add(new Attribute(attrName, null, start, afterName));
                i = afterName;
            }
        }
        return null;
    }

    private static String attribute(Tag tag, String name) {
        for (Attribute a : tag.attributes()) {
            if (a.name().equals(name)) {
                return a.value();
            }
        }
        return null;
    }

    private static int endOfTag(String s, int from) {
        int gt = s.indexOf('>', from);
        return gt < 0 ? s.length() : gt + 1;
    }

    private static int indexOfIgnoreCase(String s, String needle, int from) {
        for (int i = from; i + needle.length() <= s.length(); i++) {
            if (s.regionMatches(true, i, needle, 0, needle.length())) {
                return i;
            }
        }
        return -1;
    }

    private static boolean isAsciiLetter(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }

    // 속성 값은 글자 참조를 푼 뒤에야 코드다. 모르는 이름의 참조는 브라우저처럼 그대로 둔다(흔한 것만 안다).
    private static String decodeEntities(String value) {
        if (value == null || value.indexOf('&') < 0) {
            return value == null ? "" : value;
        }
        Matcher m = ENTITY.matcher(value);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String ref = m.group(1);
            String replacement;
            if (ref.startsWith("#x") || ref.startsWith("#X")) {
                replacement = codePoint(Integer.parseInt(ref.substring(2), 16), m.group());
            } else if (ref.startsWith("#")) {
                replacement = codePoint(Integer.parseInt(ref.substring(1)), m.group());
            } else {
                replacement = NAMED.getOrDefault(ref.toLowerCase(Locale.ROOT), m.group());
            }
            m.appendReplacement(out, Matcher.quoteReplacement(replacement));
        }
        m.appendTail(out);
        return out.toString();
    }

    private static String codePoint(int cp, String original) {
        return Character.isValidCodePoint(cp) && cp != 0 ? new String(Character.toChars(cp)) : original;
    }
}
