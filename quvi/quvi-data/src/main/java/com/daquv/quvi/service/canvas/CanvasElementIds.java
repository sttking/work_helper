package com.daquv.quvi.service.canvas;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * {@code index.html} 의 요소마다 서버가 붙이는 표식 {@code data-qid}. 사용자가 보고서 화면에서 고른 요소를
 * 원문 HTML 대신 이 값으로 가리킨다 — 모델은 그 값으로 소스에서 자리를 찾는다.
 *
 * <p>invariant: 결정적이고 멱등이다. 같은 소스면 몇 번을 돌려도 같은 결과라, 표식이 없는 옛 보고서도 따로
 * 옮기지 않는다 — 화면을 그릴 때({@code CanvasRenderer})와 수정이 소스를 읽을 때 같은 값을 얻는다.
 * 표식이 이미 있는 요소는 그대로 두고, 없는 요소와 겹친 표식(모델이 요소를 통째 복사한 경우)의 뒤쪽에만
 * 가장 큰 번호 다음부터 새 번호를 준다 — 지운 요소의 번호를 다시 쓰지 않아야 이전 표식이 다른 요소를 가리키지 않는다.
 */
public final class CanvasElementIds {

    public static final String ATTR = "data-qid";

    // 화면에 서지 않거나 따로 고를 일이 없는 것. html·head·body 는 고를 대상이 아니라 문서 자체다.
    private static final Set<String> SKIP = Set.of(
            "html", "head", "body", "meta", "link", "base", "title", "script", "style", "noscript",
            "template", "option", "optgroup", "source", "track", "param", "col", "colgroup", "area");
    // 글자 모양만 꾸미는 태그 — 고르는 쪽(web_quvi canvas-iframe.js 우클릭 스크립트)이 표식을 가진 가장 가까운
    // 조상으로 올려 고르므로 이것에는 표식이 쓰일 일이 없고, 붙이면 소스만 표식으로 덮인다.
    static final Set<String> INLINE = Set.of(
            "a", "abbr", "b", "bdi", "bdo", "br", "cite", "code", "data", "dfn", "em", "font", "i", "kbd", "label",
            "mark", "q", "s", "samp", "small", "span", "strong", "sub", "sup", "time", "u", "var", "wbr");
    // 안쪽이 태그가 아니라 글자인 요소 — 그 안의 '<' 를 태그로 읽으면 스크립트 문자열을 깨뜨린다.
    private static final Set<String> RAW_TEXT = Set.of("script", "style", "textarea", "title");
    // 안쪽에 표식을 두지 않는 요소. svg·math 는 자기만 받고(안의 rect·path 는 그림의 부품이다 — 고르는 쪽도
    // 바깥 svg 로 올린다), template·noscript 는 자기도 안쪽도 받지 않는다(JS 가 template 을 복제하면 같은 표식이
    // 여럿 생긴다).
    private static final Set<String> OPAQUE = Set.of("svg", "math", "template", "noscript");

    private static final Pattern QID = Pattern.compile(
            "\\s" + ATTR + "\\s*=\\s*(\"[^\"]*\"|'[^']*'|[^\\s>]+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern NUMBERED = Pattern.compile("q(\\d{1,9})");

    private CanvasElementIds() {}

    /** null-safe. 고칠 것이 없으면 같은 인스턴스를 돌려준다. */
    public static String stamp(String html) {
        if (html == null || html.isEmpty()) return html;
        List<int[]> tags = startTags(html);

        int max = 0;
        for (int[] t : tags) {
            String value = qidOf(html, t);
            if (value == null) continue;
            Matcher m = NUMBERED.matcher(value);
            if (m.matches()) max = Math.max(max, Integer.parseInt(m.group(1)));
        }

        StringBuilder out = new StringBuilder(html.length() + tags.size() * 16);
        Set<String> seen = new HashSet<>();
        int copied = 0;
        boolean changed = false;
        for (int[] t : tags) {
            int start = t[0];
            int end = t[1];
            String tag = html.substring(start, end + 1);
            Matcher m = QID.matcher(tag);
            if (m.find()) {
                String value = unquote(m.group(1));
                if (!value.isBlank() && seen.add(value)) continue;
                String fresh = "q" + (++max);
                seen.add(fresh);
                out.append(html, copied, start + m.start(1)).append('"').append(fresh).append('"');
                copied = start + m.end(1);
            } else {
                String fresh = "q" + (++max);
                seen.add(fresh);
                int at = html.charAt(end - 1) == '/' ? end - 1 : end;
                out.append(html, copied, at).append(' ').append(ATTR).append("=\"").append(fresh).append('"');
                copied = at;
            }
            changed = true;
        }
        if (!changed) return html;
        out.append(html, copied, html.length());
        return out.toString();
    }

    /** VFS 의 index.html 에 표식을 붙인다. null-safe. */
    public static void stampIndex(CanvasVirtualFs vfs) {
        if (vfs == null) return;
        String index = vfs.read("index.html");
        String stamped = stamp(index);
        if (stamped != index) vfs.write("index.html", stamped);
    }

    /** 표식을 붙일 시작 태그의 {@code [여는 '<' 위치, 닫는 '>' 위치]}, 문서 순서. */
    private static List<int[]> startTags(String html) {
        List<int[]> tags = new ArrayList<>();
        int n = html.length();
        int i = 0;
        while (i < n) {
            int lt = html.indexOf('<', i);
            if (lt < 0 || lt + 1 >= n) break;
            if (html.startsWith("<!--", lt)) {
                int close = html.indexOf("-->", lt + 4);
                i = close < 0 ? n : close + 3;
                continue;
            }
            char c = html.charAt(lt + 1);
            if (c == '!' || c == '?' || c == '/') {
                int gt = html.indexOf('>', lt);
                i = gt < 0 ? n : gt + 1;
                continue;
            }
            if (!Character.isLetter(c)) {
                i = lt + 1;
                continue;
            }
            int nameEnd = lt + 1;
            while (nameEnd < n && (Character.isLetterOrDigit(html.charAt(nameEnd))
                    || html.charAt(nameEnd) == '-' || html.charAt(nameEnd) == ':')) {
                nameEnd++;
            }
            String name = html.substring(lt + 1, nameEnd).toLowerCase(Locale.ROOT);
            int gt = tagEnd(html, nameEnd);
            // 닫히지 않은 태그 뒤는 손대지 않는다 — 어디가 속성이고 어디가 글자인지 모른다.
            if (gt < 0) break;
            if (!SKIP.contains(name) && !INLINE.contains(name)) tags.add(new int[] {lt, gt});
            i = gt + 1;
            boolean selfClosing = html.charAt(gt - 1) == '/';
            if (RAW_TEXT.contains(name) && !selfClosing) {
                int close = rawTextClose(html, name, i);
                i = close < 0 ? n : close;
            } else if (OPAQUE.contains(name) && !selfClosing) {
                i = closingTag(html, name, i);
            }
        }
        return tags;
    }

    // 원문 위에서 대소문자 없이 찾는다 — 문서를 소문자로 복사하면 요소마다 문서 크기만큼 들고, 길이가 달라지는
    // 글자(İ)가 있으면 복사본의 위치가 원문과 어긋난다.
    private static int rawTextClose(String html, String name, int from) {
        int len = name.length();
        for (int at = html.indexOf("</", from); at >= 0; at = html.indexOf("</", at + 1)) {
            if (html.regionMatches(true, at + 2, name, 0, len)) return at;
        }
        return -1;
    }

    // 같은 이름이 안에 또 열려도(svg 안의 svg) 짝이 맞는 닫는 태그의 '<' 위치. 없으면 문서 끝.
    private static int closingTag(String html, String name, int from) {
        Matcher m = Pattern.compile("<(/?)" + Pattern.quote(name) + "(?=[\\s>/])", Pattern.CASE_INSENSITIVE)
                .matcher(html);
        m.region(from, html.length());
        int depth = 1;
        while (m.find()) {
            depth += m.group(1).isEmpty() ? 1 : -1;
            if (depth == 0) return m.start();
        }
        return html.length();
    }

    // 따옴표 안의 '>' 는 태그 끝이 아니다.
    private static int tagEnd(String html, int from) {
        char quote = 0;
        for (int i = from; i < html.length(); i++) {
            char c = html.charAt(i);
            if (quote != 0) {
                if (c == quote) quote = 0;
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '>') {
                return i;
            } else if (c == '<') {
                return -1;
            }
        }
        return -1;
    }

    private static String qidOf(String html, int[] tag) {
        Matcher m = QID.matcher(html.substring(tag[0], tag[1] + 1));
        return m.find() ? unquote(m.group(1)) : null;
    }

    private static String unquote(String v) {
        if (v.length() >= 2 && (v.charAt(0) == '"' || v.charAt(0) == '\'')) return v.substring(1, v.length() - 1);
        return v;
    }
}
