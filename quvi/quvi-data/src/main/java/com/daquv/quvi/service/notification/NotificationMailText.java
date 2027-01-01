package com.daquv.quvi.service.notification;

import org.springframework.web.util.HtmlUtils;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 알림 글을 메일 HTML 로 — 서식 허용 목록에 드는 태그·style 만 살리고 나머지는 글자로 싣는다.
 *
 * <p>불변: 태그는 원문을 복사하지 않고 검증한 값으로 새로 만든다. 허용 밖 태그·속성·style 값이 하나라도 든 태그는 통째로
 * 글자가 되므로, script·이벤트 속성·외부 자원·javascript: 링크는 어떤 입력으로도 나갈 수 없고 부른 쪽이 쓴 것이 빠지지도 않는다.
 */
final class NotificationMailText {

    private static final int MAX_DEPTH = 20;

    private static final Set<String> INLINE = Set.of("b", "strong", "i", "em", "u", "s", "strike", "del", "sub", "sup",
            "span", "font", "a", "code", "small");
    private static final Set<String> BLOCK = Set.of("p", "div", "ul", "ol", "li", "blockquote");
    private static final Set<String> TABLE = Set.of("table", "thead", "tbody", "tr", "th", "td");
    // 표 구조 태그는 이 부모 바로 안에서만 열린다. 칸·줄의 닫는 태그를 빼먹어도 같은 표의 부모까지 닫고 연다.
    private static final Map<String, Set<String>> PARENTS = Map.of(
            "thead", Set.of("table"),
            "tbody", Set.of("table"),
            "tr", Set.of("table", "thead", "tbody"),
            "th", Set.of("tr"),
            "td", Set.of("tr"));
    // 이 태그 바로 안에는 표 구조만 선다 — 다른 글·태그가 오면 표를 닫고 표 아래에 싣는다(메일 앱마다 다르게 옮기지 않게).
    private static final Set<String> ROWS = Set.of("table", "thead", "tbody", "tr");
    // 서식 태그가 모양을 못 잡는 메일 앱을 위해 목록·인용은 기본 모양을 태그에 직접 단다. 부른 쪽의 style 이 뒤에 와 덮는다.
    private static final Map<String, String> BASE = Map.of(
            "p", "margin:0 0 8px;",
            "ul", "margin:0 0 8px;padding-left:24px;white-space:normal;",
            "ol", "margin:0 0 8px;padding-left:24px;white-space:normal;",
            "blockquote", "margin:0 0 8px 8px;padding-left:12px;border-left:1px solid #ccc;",
            // 근거 표와 같은 모양
            "table", "border-collapse:collapse;font-size:13px;margin:0 0 8px;",
            "th", "border:1px solid #d0d7de;padding:4px 8px;background-color:#f6f8fa;text-align:left;",
            "td", "border:1px solid #d0d7de;padding:4px 8px;");

    private static final String LENGTH = "-?\\d{1,3}(\\.\\d+)?(px|pt|em|rem|%)|0";
    private static final String SIZE = "\\d{1,3}(\\.\\d+)?(px|pt|em|rem|%)|0";
    private static final String COLOR = "#[0-9a-f]{3,8}|[a-z]{3,20}"
            + "|rgba?\\(\\s*\\d{1,3}%?\\s*(,\\s*\\d{1,3}%?\\s*){2}(,\\s*(0|1|0?\\.\\d+)\\s*)?\\)";
    private static final String BORDER_STYLE = "solid|dashed|dotted|double";
    private static final String FONT_FAMILY = "[a-z0-9가-힣 ,'_-]{1,100}";
    // style 은 이 속성만, 값은 이 모양만 싣는다 — url()·expression·position 처럼 자원을 부르거나 화면을 덮는 것은 모양이 안 맞는다.
    private static final Map<String, Pattern> STYLE = new LinkedHashMap<>();

    static {
        STYLE.put("color", ci(COLOR));
        STYLE.put("background-color", ci(COLOR));
        STYLE.put("font-size", ci("\\d{1,3}(\\.\\d+)?(px|pt|em|rem|%)|xx-small|x-small|small|medium|large|x-large"
                + "|xx-large|smaller|larger"));
        STYLE.put("font-family", ci(FONT_FAMILY));
        STYLE.put("font-weight", ci("normal|bold|bolder|lighter|[1-9]00"));
        STYLE.put("font-style", ci("normal|italic|oblique"));
        STYLE.put("text-decoration", ci("(none|underline|line-through|overline)( (underline|line-through|overline))*"));
        STYLE.put("text-align", ci("left|right|center|justify|start|end"));
        STYLE.put("line-height", ci("normal|\\d{1,3}(\\.\\d+)?(px|pt|em|rem|%)?"));
        STYLE.put("margin-left", ci(LENGTH));
        STYLE.put("padding-left", ci(LENGTH));
        STYLE.put("text-indent", ci(LENGTH));
        STYLE.put("border", ci("none|0|(\\d{1,2}(\\.\\d+)?px|thin|medium|thick) (" + BORDER_STYLE + ")( (" + COLOR + "))?"));
        STYLE.put("border-collapse", ci("collapse|separate"));
        STYLE.put("padding", ci("(" + SIZE + ")( (" + SIZE + ")){0,3}"));
        STYLE.put("width", ci("\\d{1,4}px|\\d{1,3}(\\.\\d+)?%|auto"));
        STYLE.put("vertical-align", ci("top|middle|bottom|baseline"));
        STYLE.put("white-space", ci("normal|nowrap|pre|pre-wrap|pre-line"));
    }

    // 태그마다 받는 속성. 여기 없는 태그는 style 만 받는다.
    private static final Map<String, Set<String>> ATTRS = Map.of(
            "a", Set.of("href", "style"),
            "font", Set.of("color", "size", "face", "style"),
            "th", Set.of("colspan", "rowspan", "style"),
            "td", Set.of("colspan", "rowspan", "style"));

    private static final Pattern FONT_COLOR = ci(COLOR);
    private static final Pattern FONT_SIZE = Pattern.compile("[1-7]");
    private static final Pattern FONT_FACE = ci(FONT_FAMILY);
    private static final Pattern SPAN = Pattern.compile("[1-9]\\d?");
    private static final Pattern HREF = Pattern.compile("https?://[^\\s\"'<>]{1,2000}", Pattern.CASE_INSENSITIVE);

    // 속성은 따옴표로 감싼 것만 태그로 읽는다 — 모양이 어긋난 태그는 통째로 글자가 된다.
    private static final Pattern TAG = Pattern.compile(
            "<(/?)([a-zA-Z][a-zA-Z0-9]*)((?:\\s+[a-zA-Z-]+\\s*=\\s*(?:\"[^\"<>]*\"|'[^'<>]*'))*)\\s*(/?)>");
    private static final Pattern ATTR = Pattern.compile("([a-zA-Z-]+)\\s*=\\s*(?:\"([^\"<>]*)\"|'([^'<>]*)')");
    // 서식 태그로 바뀐 뒤 같은 허용 목록을 지나므로, 이 변환이 새 태그 종류를 여는 일은 없다. 줄을 넘는 짝은 잇지 않는다.
    private static final Pattern BOLD = Pattern.compile("\\*\\*(?=\\S)([^\\n]+?)(?<=\\S)\\*\\*");
    // html() 이 만든 태그만 읽는다 — 글은 escape 되어 있고 속성 값에 꺾쇠가 들 수 없어, 이 모양 밖의 '<' 는 없다.
    private static final Pattern OWN_TAG = Pattern.compile("<(/?)([a-z]+)((?: [a-z]+=\"[^\"]*\")*)>");
    private static final Pattern OWN_HREF = Pattern.compile(" href=\"([^\"]*)\"");

    private final StringBuilder out = new StringBuilder();
    private final Deque<String> open = new ArrayDeque<>();
    // 블록 태그·<br> 바로 뒤의 줄바꿈 하나는 버린다 — white-space:pre-wrap 안에서 한 번 더 띄우지 않게.
    private boolean afterBreak;

    private NotificationMailText() {
    }

    static String html(String text) {
        return new NotificationMailText().render(BOLD.matcher(text).replaceAll("<strong>$1</strong>"));
    }

    /**
     * 받은 사람이 메일에서 읽은 글을 서식 없이 — 서식 태그는 줄바꿈·목록 표시·칸 구분으로 바뀌고, 메일에서 글자로 보인 태그는 글자
     * 그대로 남는다. 태그 없는 글의 공백·줄바꿈은 쓴 대로다.
     */
    static String plain(String text) {
        // 메일과 같은 판정을 거친 결과에서 걷는다 — 원문에서 걸으면 메일에 글자로 보인 태그까지 지워진다.
        // **…** 는 서식 태그가 아니라 메일에서만 굵게 바뀌는 표기라, 거치지 않고 쓴 대로 둔다.
        String html = new NotificationMailText().render(text);
        StringBuilder out = new StringBuilder();
        Deque<int[]> lists = new ArrayDeque<>();
        Deque<String[]> links = new ArrayDeque<>();
        boolean firstCell = false;
        int tagBreakAt = -1;
        Matcher m = OWN_TAG.matcher(html);
        int i = 0;
        while (m.find()) {
            out.append(HtmlUtils.htmlUnescape(html.substring(i, m.start())));
            i = m.end();
            boolean closing = !m.group(1).isEmpty();
            switch (m.group(2)) {
                case "br" -> out.append('\n');
                case "p", "div", "blockquote", "table", "thead", "tbody" -> tagBreakAt = lineBreak(out, tagBreakAt);
                case "ul", "ol" -> {
                    tagBreakAt = lineBreak(out, tagBreakAt);
                    if (closing) {
                        lists.poll();
                    } else {
                        lists.push(new int[]{m.group(2).equals("ol") ? 1 : 0});
                    }
                }
                case "li" -> {
                    tagBreakAt = lineBreak(out, tagBreakAt);
                    if (!closing) {
                        out.append("  ".repeat(Math.max(0, lists.size() - 1)));
                        int[] list = lists.peek();
                        out.append(list == null || list[0] == 0 ? "- " : list[0]++ + ". ");
                    }
                }
                case "tr" -> {
                    tagBreakAt = lineBreak(out, tagBreakAt);
                    firstCell = true;
                }
                case "td", "th" -> {
                    if (!closing && !firstCell) {
                        out.append(" | ");
                    }
                    firstCell = false;
                }
                case "a" -> {
                    if (!closing) {
                        Matcher href = OWN_HREF.matcher(m.group(3));
                        links.push(new String[]{String.valueOf(out.length()),
                                href.find() ? HtmlUtils.htmlUnescape(href.group(1)) : ""});
                    } else if (!links.isEmpty()) {
                        String[] link = links.pop();
                        if (!out.substring(Integer.parseInt(link[0])).strip().equals(link[1])) {
                            out.append(" (").append(link[1]).append(')');
                        }
                    }
                }
                default -> {
                }
            }
        }
        out.append(HtmlUtils.htmlUnescape(html.substring(i)));
        // 마지막 블록을 닫으며 넣은 줄바꿈은 글 끝에 남기지 않는다 — 쓴 사람의 줄바꿈이 아니다.
        if (out.length() == tagBreakAt) {
            out.setLength(out.length() - 1);
        }
        return out.toString();
    }

    /** @return 줄바꿈을 넣었으면 넣은 뒤의 길이, 아니면 {@code tagBreakAt} 그대로 */
    private static int lineBreak(StringBuilder out, int tagBreakAt) {
        if (out.isEmpty() || out.charAt(out.length() - 1) == '\n') {
            return tagBreakAt;
        }
        out.append('\n');
        return out.length();
    }

    private String render(String text) {
        Matcher tag = TAG.matcher(text);
        int i = 0;
        while (i < text.length()) {
            int lt = text.indexOf('<', i);
            if (lt < 0) {
                appendText(text.substring(i));
                break;
            }
            appendText(text.substring(i, lt));
            tag.region(lt, text.length());
            if (tag.lookingAt() && accept(tag)) {
                i = tag.end();
            } else {
                appendText("<");
                i = lt + 1;
            }
        }
        while (!open.isEmpty()) {
            close(open.pop());
        }
        return out.toString();
    }

    private void appendText(String s) {
        if (s.isEmpty()) {
            return;
        }
        if (inRows()) {
            if (s.isBlank()) {
                return;
            }
            closeTable();
        }
        if (afterBreak) {
            afterBreak = false;
            if (s.startsWith("\r\n")) {
                s = s.substring(2);
            } else if (s.startsWith("\n")) {
                s = s.substring(1);
            }
        }
        out.append(HtmlUtils.htmlEscape(s));
    }

    private boolean accept(Matcher tag) {
        boolean closing = !tag.group(1).isEmpty();
        boolean selfClosing = !tag.group(4).isEmpty();
        String name = tag.group(2).toLowerCase(Locale.ROOT);
        if (name.equals("br")) {
            if (closing) {
                return false;
            }
            if (inRows()) {
                closeTable();
            }
            out.append("<br>");
            afterBreak = true;
            return true;
        }
        if (!BLOCK.contains(name) && !INLINE.contains(name) && !TABLE.contains(name)) {
            return false;
        }
        if (closing) {
            if (!tag.group(3).isEmpty() || selfClosing) {
                return false;
            }
            if (open.contains(name)) {
                while (!open.peek().equals(name)) {
                    close(open.pop());
                }
                close(open.pop());
            }
            return true;
        }
        if (selfClosing || open.size() >= MAX_DEPTH) {
            return false;
        }
        String opened = openTag(name, tag.group(3));
        if (opened == null) {
            return false;
        }
        Set<String> parents = PARENTS.get(name);
        if (parents == null) {
            if (inRows()) {
                closeTable();
            }
        } else {
            String parent = nearest(parents);
            if (parent == null) {
                return false;
            }
            while (!open.peek().equals(parent)) {
                close(open.pop());
            }
        }
        if (isBlock(name)) {
            trimTrailingNewline();
            afterBreak = true;
        } else {
            afterBreak = false;
        }
        out.append(opened);
        open.push(name);
        return true;
    }

    private boolean inRows() {
        return !open.isEmpty() && ROWS.contains(open.peek());
    }

    private void closeTable() {
        String name;
        do {
            name = open.pop();
            close(name);
        } while (!name.equals("table"));
    }

    /** @return 열린 태그 중 가장 안쪽의 parents 하나. 그 사이에 다른 표가 열려 있거나 없으면 null */
    private String nearest(Set<String> parents) {
        for (String name : open) {
            if (parents.contains(name)) {
                return name;
            }
            if (name.equals("table")) {
                return null;
            }
        }
        return null;
    }

    private static boolean isBlock(String name) {
        return BLOCK.contains(name) || TABLE.contains(name);
    }

    private void close(String name) {
        if (isBlock(name)) {
            trimTrailingNewline();
            afterBreak = true;
        } else {
            afterBreak = false;
        }
        out.append("</").append(name).append('>');
    }

    private void trimTrailingNewline() {
        int n = out.length();
        if (n > 0 && out.charAt(n - 1) == '\n') {
            out.setLength(n > 1 && out.charAt(n - 2) == '\r' ? n - 2 : n - 1);
        }
    }

    /** @return 새로 만든 여는 태그. 속성·style 값 하나라도 허용 모양이 아니거나 a 에 href 가 없으면 null */
    private static String openTag(String name, String rawAttrs) {
        Map<String, String> attrs = new LinkedHashMap<>();
        Matcher m = ATTR.matcher(rawAttrs);
        while (m.find()) {
            String attr = m.group(1).toLowerCase(Locale.ROOT);
            // 같은 속성이 두 번이면 하나는 빠지게 되므로 허용 밖과 같이 본다.
            if (!ATTRS.getOrDefault(name, Set.of("style")).contains(attr)
                    || attrs.putIfAbsent(attr, m.group(2) != null ? m.group(2) : m.group(3)) != null) {
                return null;
            }
        }
        StringBuilder tag = new StringBuilder("<").append(name);
        if (name.equals("a")) {
            String href = attrs.get("href") == null ? "" : HtmlUtils.htmlUnescape(attrs.get("href")).strip();
            if (!HREF.matcher(href).matches()) {
                return null;
            }
            tag.append(" href=\"").append(HtmlUtils.htmlEscape(href)).append('"');
        } else if (name.equals("font")) {
            if (!appendIfMatches(tag, "color", attrs.get("color"), FONT_COLOR)
                    || !appendIfMatches(tag, "size", attrs.get("size"), FONT_SIZE)
                    || !appendIfMatches(tag, "face", attrs.get("face"), FONT_FACE)) {
                return null;
            }
        } else if (name.equals("th") || name.equals("td")) {
            if (!appendIfMatches(tag, "colspan", attrs.get("colspan"), SPAN)
                    || !appendIfMatches(tag, "rowspan", attrs.get("rowspan"), SPAN)) {
                return null;
            }
        }
        String cleaned = cleanStyle(attrs.get("style"));
        if (cleaned == null) {
            return null;
        }
        String style = BASE.getOrDefault(name, "") + cleaned;
        if (!style.isEmpty()) {
            tag.append(" style=\"").append(style).append('"');
        }
        return tag.append('>').toString();
    }

    /** @return 값이 없거나 허용 모양이면 true, 허용 밖 값이면 false */
    private static boolean appendIfMatches(StringBuilder tag, String attr, String value, Pattern allowed) {
        if (value == null) {
            return true;
        }
        if (!allowed.matcher(value.strip()).matches()) {
            return false;
        }
        tag.append(' ').append(attr).append("=\"").append(value.strip()).append('"');
        return true;
    }

    static List<String> styleProperties() {
        return List.copyOf(STYLE.keySet());
    }

    /** @return 허용 밖 속성·값이거나 모양이 어긋난 첫 선언(앞뒤 공백을 뗀 것). 모두 허용이면 null */
    static String rejectedDeclaration(String style) {
        if (style == null) {
            return null;
        }
        for (String declaration : style.split(";")) {
            if (cleanStyle(declaration) == null) {
                return declaration.strip();
            }
        }
        return null;
    }

    /**
     * 메일 서식과 글의 style 이 같은 허용 목록을 지난다 — 둘 다 메일 HTML 의 style 속성에 그대로 들어간다.
     *
     * @return 다시 쓴 선언들({@code 속성:값;} 의 이음). 허용 밖 속성·값이나 모양이 어긋난 선언이 하나라도 있으면 null
     */
    static String cleanStyle(String style) {
        if (style == null) {
            return "";
        }
        StringBuilder kept = new StringBuilder();
        for (String declaration : style.split(";")) {
            if (declaration.isBlank()) {
                continue;
            }
            int colon = declaration.indexOf(':');
            if (colon < 0) {
                return null;
            }
            String property = declaration.substring(0, colon).strip().toLowerCase(Locale.ROOT);
            String value = declaration.substring(colon + 1).strip();
            Pattern allowed = STYLE.get(property);
            if (allowed == null || !allowed.matcher(value).matches()) {
                return null;
            }
            kept.append(property).append(':').append(value).append(';');
        }
        return kept.toString();
    }

    private static Pattern ci(String regex) {
        return Pattern.compile(regex, Pattern.CASE_INSENSITIVE);
    }
}
