package com.daquv.quviagent.runtime.tool.webpage;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;

/**
 * HTML → 모델이 읽는 Markdown. 제목·문단·목록·표·코드·링크를 남기고 스크립트·꾸밈·보이지 않는 요소를 버린다. 페이지가 본문 자리를
 * 표시했으면({@code main} 등) 그 안만 읽는다.
 */
final class HtmlMarkdown {

    private static final String DROPPED = "script, style, template, noscript, svg, canvas, iframe, object, embed, head, "
            + "select, input, textarea, [hidden], [aria-hidden=true], [style~=(?i)display\\s*:\\s*none]";
    private static final Set<String> BLOCKS = Set.of("address", "article", "aside", "blockquote", "body", "center", "dd",
            "details", "dialog", "div", "dl", "dt", "fieldset", "figcaption", "figure", "footer", "form", "h1", "h2",
            "h3", "h4", "h5", "h6", "header", "hr", "li", "main", "nav", "ol", "p", "pre", "section", "summary", "table",
            "tbody", "td", "tfoot", "th", "thead", "tr", "ul");
    // 본문 표시가 있어도 이보다 짧으면 껍데기로 본다 — 글은 그 밖에 있다.
    private static final int MIN_MAIN_CHARS = 200;
    // 악의적으로 깊은 문서가 스택과 들여쓰기를 끝없이 쌓지 못하게 — 넘으면 글만 남긴다.
    private static final int MAX_DEPTH = 300;
    private static final int MAX_NESTING = 20;
    private static final int MAX_COLUMNS = 100;
    // 칸 하나의 구분자 " | "
    private static final int CELL_CHARS = 3;

    // 만들 수 있는 남은 글자 — 표의 칸·긴 base 주소·겹친 들여쓰기는 작은 문서를 수백 배로 불린다. 다 쓰면 그 자리에서 멈춘다.
    private int left;
    private boolean cut;

    private HtmlMarkdown(int maxChars) {
        this.left = maxChars;
    }

    /** @param cut 상한에서 끊은 앞부분이다 */
    record Result(String text, boolean cut) {}

    static Result of(Document doc, int maxChars) {
        doc.select(DROPPED).remove();
        HtmlMarkdown markdown = new HtmlMarkdown(maxChars);
        Blocks blocks = markdown.new Blocks(0);
        blocks.walk(main(doc), 0);
        return new Result(String.join("\n\n", blocks.done()), markdown.cut);
    }

    private String take(String text) {
        if (text.length() <= left) {
            left -= text.length();
            return text;
        }
        String head = text.substring(0, left);
        left = 0;
        cut = true;
        return head;
    }

    // 잘리면 뜻이 달라지는 것(주소·칸)은 통째로 싣거나 싣지 않는다.
    private boolean fits(int chars) {
        if (chars > left) {
            left = 0;
            cut = true;
            return false;
        }
        left -= chars;
        return true;
    }

    private static Element main(Document doc) {
        for (String mark : List.of("main, [role=main]", "article")) {
            List<Element> found = doc.select(mark);
            // 여럿이면 목록의 카드들이다 — 하나만 읽으면 나머지가 말없이 빠진다.
            if (found.size() == 1 && found.get(0).text().length() >= MIN_MAIN_CHARS) {
                return found.get(0);
            }
        }
        return doc.body();
    }

    /** 문단들 — 이어지는 inline 은 한 문단으로 모은다. */
    private final class Blocks {
        private final List<String> out = new ArrayList<>();
        private final StringBuilder line = new StringBuilder();
        // 목록·인용·표 안쪽의 겹
        private final int nesting;

        Blocks(int nesting) {
            this.nesting = nesting;
        }

        List<String> done() {
            flush();
            return out;
        }

        private void flush() {
            add(tidy(line.toString()));
            line.setLength(0);
        }

        private void add(String block) {
            if (!block.isBlank()) {
                out.add(block);
            }
        }

        void walk(Element parent, int depth) {
            if (depth > MAX_DEPTH) {
                line.append(take(parent.text()));
                return;
            }
            for (Node node : parent.childNodes()) {
                if (cut) {
                    return;
                }
                if (!(node instanceof Element e)) {
                    inline(node, line, depth);
                    continue;
                }
                String tag = e.normalName();
                if (!BLOCKS.contains(tag)) {
                    if (!tag.equals("a") && e.children().stream().anyMatch(c -> BLOCKS.contains(c.normalName()))) {
                        walk(e, depth + 1);
                    } else {
                        inline(e, line, depth);
                    }
                    continue;
                }
                flush();
                block(e, tag, depth);
                flush();
            }
        }

        private void block(Element e, String tag, int depth) {
            switch (tag) {
                case "h1", "h2", "h3", "h4", "h5", "h6" -> {
                    String title = oneLine(e, depth);
                    add(title.isEmpty() ? "" : "#".repeat(tag.charAt(1) - '0') + " " + title);
                }
                case "hr" -> add("---");
                case "pre" -> {
                    String code = take(e.wholeText().stripTrailing());
                    String fence = code.contains("```") ? "~~~~" : "```";
                    add(code.isBlank() ? "" : fence + "\n" + code + "\n" + fence);
                }
                case "ul", "ol" -> list(e, tag.equals("ol"), depth);
                case "blockquote" -> add(prefixed(inner(e, depth), "> ", "> "));
                case "table" -> table(e, depth);
                default -> walk(e, depth + 1);
            }
        }

        private String inner(Element e, int depth) {
            if (nesting >= MAX_NESTING) {
                return take(e.text());
            }
            Blocks blocks = new Blocks(nesting + 1);
            blocks.walk(e, depth + 1);
            return String.join("\n", blocks.done());
        }

        private void list(Element list, boolean ordered, int depth) {
            List<String> items = new ArrayList<>();
            int number = 1;
            for (Element item : list.children()) {
                if (cut) {
                    break;
                }
                String text = inner(item, depth);
                if (!text.isBlank()) {
                    items.add(prefixed(text, ordered ? number++ + ". " : "- ", "  "));
                }
            }
            add(String.join("\n", items));
        }

        private void table(Element table, int depth) {
            List<Element> rows = new ArrayList<>();
            for (Element child : table.children()) {
                if (child.normalName().equals("tr")) {
                    rows.add(child);
                } else if (Set.of("thead", "tbody", "tfoot").contains(child.normalName())) {
                    child.children().stream().filter(c -> c.normalName().equals("tr")).forEach(rows::add);
                } else {
                    walk(child, depth + 1);
                    flush();
                }
            }
            int columns = rows.stream().mapToInt(r -> r.childrenSize()).max().orElse(0);
            if (columns < 2 || rows.size() < 2 || !table.select("table table, td ul, td p + p").isEmpty()) {
                // 배치에 쓴 표다 — 칸의 내용을 차례로 읽는다.
                rows.forEach(r -> r.children().forEach(cell -> {
                    walk(cell, depth + 1);
                    flush();
                }));
                return;
            }
            List<List<String>> cells = new ArrayList<>();
            int width = 0;
            for (Element row : rows) {
                if (cut) {
                    break;
                }
                List<String> line = new ArrayList<>();
                for (Element cell : row.children()) {
                    if (!fits(CELL_CHARS)) {
                        break;
                    }
                    line.add(oneLine(cell, depth).replace("|", "\\|"));
                    for (int span = span(cell); span > 1 && line.size() < MAX_COLUMNS && fits(CELL_CHARS); span--) {
                        line.add("");
                    }
                }
                width = Math.max(width, line.size());
                cells.add(line);
            }
            StringBuilder text = new StringBuilder();
            for (int i = 0; i < cells.size(); i++) {
                List<String> line = cells.get(i);
                // 짧은 행은 그대로 둔다 — Markdown 은 첫 줄의 칸 수만 구분줄과 맞으면 된다.
                while (i == 0 && line.size() < width) {
                    line.add("");
                }
                text.append(i == 0 ? "" : "\n").append("| ").append(String.join(" | ", line)).append(" |");
                if (i == 0) {
                    text.append("\n|").append(" --- |".repeat(width));
                }
            }
            add(text.toString());
        }

        private int span(Element cell) {
            try {
                return Integer.parseInt(cell.attr("colspan").strip());
            } catch (NumberFormatException e) {
                return 1;
            }
        }

        private String oneLine(Element e, int depth) {
            StringBuilder sb = new StringBuilder();
            children(e, sb, depth);
            return tidy(sb.toString()).replaceAll("\\s*\\n\\s*", " ");
        }
    }

    private void children(Element e, StringBuilder to, int depth) {
        if (depth > MAX_DEPTH) {
            to.append(take(e.text()));
            return;
        }
        for (Node child : e.childNodes()) {
            if (cut) {
                return;
            }
            inline(child, to, depth + 1);
        }
    }

    // 줄바꿈은 br 만 만든다 — 원문의 줄바꿈은 빈칸이다.
    private void inline(Node node, StringBuilder to, int depth) {
        if (node instanceof TextNode text) {
            to.append(take(text.getWholeText().replaceAll("\\s+", " ")));
            return;
        }
        if (!(node instanceof Element e)) {
            return;
        }
        switch (e.normalName()) {
            case "br" -> to.append('\n');
            case "img" -> {
                String alt = take(e.attr("alt").strip());
                if (!alt.isEmpty()) {
                    String src = e.absUrl("src");
                    to.append(web(src) && fits(src.length()) ? "![" + alt + "](" + src + ")" : alt);
                }
            }
            case "a" -> {
                String text = wrapped(e, depth).replaceAll("\\s*\\n\\s*", " ");
                String href = text.isEmpty() || e.attr("href").startsWith("#") ? "" : e.absUrl("href");
                to.append(!web(href) || !fits(href.length()) ? text : "[" + text + "](" + href + ")");
            }
            case "code", "kbd", "samp" -> marked(e, "`", to, depth);
            case "strong", "b" -> marked(e, "**", to, depth);
            case "em", "i" -> marked(e, "*", to, depth);
            default -> {
                boolean block = BLOCKS.contains(e.normalName());
                to.append(block ? " " : "");
                children(e, to, depth);
                to.append(block ? " " : "");
            }
        }
    }

    private void marked(Element e, String mark, StringBuilder to, int depth) {
        String text = wrapped(e, depth);
        to.append(text.isEmpty() ? " " : mark + text + mark);
    }

    private String wrapped(Element e, int depth) {
        StringBuilder sb = new StringBuilder();
        children(e, sb, depth);
        return tidy(sb.toString());
    }

    private static boolean web(String url) {
        return url.startsWith("http://") || url.startsWith("https://");
    }

    private static String tidy(String text) {
        return text.replace('\u00a0', ' ').replaceAll("[ \\t]+", " ").replaceAll(" ?\\n ?", "\n")
                .replaceAll("\\n{3,}", "\n\n").strip();
    }

    private String prefixed(String text, String first, String rest) {
        if (text.isBlank()) {
            return "";
        }
        long lines = text.chars().filter(c -> c == '\n').count();
        // 들여쓰기까지 실을 자리가 없으면 글만 남긴다.
        return fits((int) Math.min(Integer.MAX_VALUE, first.length() + lines * rest.length()))
                ? first + text.replace("\n", "\n" + rest) : text;
    }
}
