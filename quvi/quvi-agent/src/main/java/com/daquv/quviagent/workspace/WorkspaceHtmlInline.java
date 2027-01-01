package com.daquv.quviagent.workspace;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 진입 HTML 이 상대 경로로 부르는 stylesheet·script·그림·글꼴을 같은 폴더의 파일 내용으로 채워 파일 하나로 합친다 — Canvas 는 페이지를
 * 한 문서로 그리고 곁 파일을 주소로 부르지 않는다.
 *
 * <p>함정: 폴더 밖·외부 주소·절대 경로 참조와 폴더에 없는 파일은 건드리지 않는다. 합친 script 본문의 {@code </script} 와
 * stylesheet 본문의 {@code </style} 은 이스케이프한다 — 그대로 두면 문서가 거기서 끊긴다.
 */
public final class WorkspaceHtmlInline {

    /** 페이지 곁의 파일들 — 경로는 폴더 기준이고 폴더 밖으로 나가지 않는다. 채울 수 없으면 null. */
    interface Folder {
        String text(String path);

        /** 그림이나 글꼴의 {@code data:} 주소. */
        String data(String path);
    }

    private static final Pattern LINK = Pattern.compile("<link\\b[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern SCRIPT = Pattern.compile(
            "<script\\b([^>]*)>\\s*</script\\s*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern SCRIPT_WHOLE = Pattern.compile(
            "<script\\b[^>]*>.*?</script\\s*>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern HREF = attribute("href");
    private static final Pattern SRC = attribute("src");
    private static final Pattern REL_STYLESHEET = Pattern.compile("\\brel\\s*=\\s*[\"']?[^\"'>]*stylesheet", Pattern.CASE_INSENSITIVE);
    private static final Pattern EXTERNAL = Pattern.compile("^([a-z][a-z0-9+.-]*:|//|#|/)", Pattern.CASE_INSENSITIVE);
    // 그림을 부르는 태그. 여는 태그만 본다.
    private static final Pattern PICTURED = Pattern.compile(
            "<(?:img|source|input|video|image|body|table|td|th)\\b[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern PICTURE = Pattern.compile(
            "(?<=\\s)(src|poster|background|href|xlink:href)\\s*=\\s*(?:([\"'])(.*?)\\2|([^\\s\"'>]+))", Pattern.CASE_INSENSITIVE);
    private static final Pattern SRCSET = Pattern.compile("\\ssrcset\\s*=\\s*([\"'])(.*?)\\1", Pattern.CASE_INSENSITIVE);
    private static final Pattern STYLE = Pattern.compile("(<style\\b[^>]*>)(.*?)(</style\\s*>)", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern STYLE_ATTRIBUTE = Pattern.compile("(?<=\\s)style\\s*=\\s*([\"'])(.*?)\\1", Pattern.CASE_INSENSITIVE);
    private static final Pattern URL = Pattern.compile("url\\(\\s*([\"']?)([^\"')]+)\\1\\s*\\)", Pattern.CASE_INSENSITIVE);
    private static final Pattern IMPORT = Pattern.compile(
            "@import\\s+(?:url\\(\\s*)?([\"']?)([^\"')\\s;]+)\\1\\s*\\)?\\s*([^;]*);", Pattern.CASE_INSENSITIVE);
    private static final int MAX_IMPORT_DEPTH = 5;

    private WorkspaceHtmlInline() {
    }

    /**
     * @param html 진입 파일 본문
     * @param files 폴더의 글 파일 — 키는 진입 파일이 선 폴더 기준 경로(진입 파일 자신 포함 가능)
     */
    public static String inline(String html, Map<String, String> files) {
        return inline(html, "", new Folder() {
            @Override
            public String text(String path) {
                return files.get(path);
            }

            @Override
            public String data(String path) {
                return null;
            }
        });
    }

    /** @param at 페이지가 선 자리 — {@code files} 의 뿌리에서 본 폴더, 뿌리면 빈 문자열 */
    static String inline(String html, String at, Folder files) {
        String drawn = outsideScripts(html, part -> placed(part, at, files));
        return replaceAll(SCRIPT, drawn, tag -> {
            Matcher open = SCRIPT.matcher(tag);
            if (!open.matches()) {
                return tag;
            }
            String attrs = open.group(1);
            Matcher src = SRC.matcher(attrs);
            String path = src.find() ? pathOf(at, value(src)) : null;
            String js = path == null ? null : files.text(path);
            if (js == null) {
                return tag;
            }
            String rest = (attrs.substring(0, src.start()) + attrs.substring(src.end())).strip();
            return "<script" + (rest.isEmpty() ? "" : " " + rest) + ">"
                    + js.replaceAll("(?i)</script", "<\\\\/script") + "</script>";
        });
    }

    // script 가 글로 든 태그를 채우면 따옴표가 어긋나 그 script 전체가 멈춘다.
    private static String outsideScripts(String html, UnaryOperator<String> fn) {
        Matcher script = SCRIPT_WHOLE.matcher(html);
        StringBuilder out = new StringBuilder();
        int from = 0;
        while (script.find()) {
            out.append(fn.apply(html.substring(from, script.start()))).append(script.group());
            from = script.end();
        }
        return out.append(fn.apply(html.substring(from))).toString();
    }

    private static String placed(String html, String at, Folder files) {
        String pictured = replaceAll(PICTURED, html, tag -> pictures(tag, at, files));
        pictured = replaceAll(STYLE_ATTRIBUTE, pictured, a -> styleAttribute(a, at, files));
        pictured = replaceAll(STYLE, pictured, block -> {
            Matcher m = STYLE.matcher(block);
            return m.matches() ? m.group(1) + css(m.group(2), at, files, new ArrayDeque<>()) + m.group(3) : block;
        });
        return replaceAll(LINK, pictured, tag -> {
            if (!REL_STYLESHEET.matcher(tag).find()) {
                return tag;
            }
            String path = pathOf(at, valueOf(HREF, tag));
            String css = path == null ? null : files.text(path);
            return css == null ? tag : "<style>" + css(css, folderOf(path), files, new ArrayDeque<>(List.of(path))) + "</style>";
        });
    }

    private static String pictures(String tag, String at, Folder files) {
        boolean[] placed = new boolean[1];
        String out = replaceAll(PICTURE, tag, a -> {
            String[] parts = a.split("=", 2);
            String data = data(files, pathOf(at, unquoted(parts[1].strip())));
            if (data == null) {
                return a;
            }
            placed[0] = true;
            return parts[0].strip() + "=\"" + data + "\"";
        });
        // 화면 폭에 따라 고르는 다른 크기들 — 첫째 것을 쓴다.
        return replaceAll(SRCSET, out, a -> {
            Matcher m = SRCSET.matcher(a);
            if (placed[0] || !m.matches()) {
                return placed[0] ? "" : a;
            }
            String data = data(files, pathOf(at, m.group(2).strip().split("[\\s,]", 2)[0]));
            return data == null ? a : " srcset=\"" + data + "\"";
        });
    }

    private static String styleAttribute(String attribute, String at, Folder files) {
        int quote = attribute.indexOf('=') + 1;
        String value = attribute.substring(quote).strip();
        char mark = value.charAt(0);
        // data: 주소에는 따옴표가 없어 어느 따옴표 안에도 그대로 선다.
        return "style=" + mark + urls(value.substring(1, value.length() - 1), at, files, "") + mark;
    }

    /** @param reading 지금 읽는 중인 stylesheet 들 — 서로 부르는 파일이 끝없이 돌지 않게 */
    private static String css(String css, String at, Folder files, Deque<String> reading) {
        String whole = replaceAll(IMPORT, css, rule -> {
            Matcher m = IMPORT.matcher(rule);
            String path = m.matches() ? pathOf(at, m.group(2)) : null;
            String text = path == null || reading.contains(path) || reading.size() > MAX_IMPORT_DEPTH ? null : files.text(path);
            if (text == null) {
                return rule;
            }
            reading.push(path);
            String inside = css(text, folderOf(path), files, reading);
            reading.pop();
            String media = m.group(3).strip();
            return media.isEmpty() ? inside : "@media " + media + "{" + inside + "}";
        });
        return urls(whole, at, files, "\"").replaceAll("(?i)</(style)", "<\\\\/$1");
    }

    private static String urls(String css, String at, Folder files, String quote) {
        return replaceAll(URL, css, u -> {
            Matcher m = URL.matcher(u);
            String data = m.matches() ? data(files, pathOf(at, m.group(2).strip())) : null;
            return data == null ? u : "url(" + quote + data + quote + ")";
        });
    }

    private static String data(Folder files, String path) {
        return path == null ? null : files.data(path);
    }

    private static Pattern attribute(String name) {
        return Pattern.compile("\\b" + name + "\\s*=\\s*(?:([\"'])(.*?)\\1|([^\\s\"'>]+))", Pattern.CASE_INSENSITIVE);
    }

    private static String valueOf(Pattern attribute, String tag) {
        Matcher m = attribute.matcher(tag);
        return m.find() ? value(m) : null;
    }

    private static String value(Matcher attribute) {
        return attribute.group(2) == null ? attribute.group(3) : attribute.group(2);
    }

    private static String unquoted(String value) {
        return value.startsWith("\"") || value.startsWith("'") ? value.substring(1, value.length() - 1) : value;
    }

    private static String folderOf(String path) {
        return path.substring(0, path.lastIndexOf('/') + 1);
    }

    /** 폴더 밖을 가리키면 null. */
    private static String pathOf(String at, String ref) {
        if (ref == null || ref.isBlank() || EXTERNAL.matcher(ref).find()) {
            return null;
        }
        List<String> parts = new ArrayList<>(at.isEmpty() ? List.of() : Arrays.asList(at.split("/")));
        for (String part : decoded(ref.replace("&amp;", "&").split("[?#]")[0]).replace('\\', '/').split("/")) {
            if (part.isEmpty() || part.equals(".")) {
                continue;
            }
            if (part.equals("..")) {
                if (parts.isEmpty()) {
                    return null;
                }
                parts.remove(parts.size() - 1);
            } else {
                parts.add(part);
            }
        }
        return parts.isEmpty() ? null : String.join("/", parts);
    }

    private static String decoded(String path) {
        if (path.indexOf('%') < 0) {
            return path;
        }
        try {
            // 주소의 + 는 빈칸이 아니다.
            return URLDecoder.decode(path.replace("+", "%2B"), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return path;
        }
    }

    private static String replaceAll(Pattern pattern, String text, UnaryOperator<String> fn) {
        Matcher m = pattern.matcher(text);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            m.appendReplacement(out, Matcher.quoteReplacement(fn.apply(m.group())));
        }
        m.appendTail(out);
        return out.toString();
    }
}
