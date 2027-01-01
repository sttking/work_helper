package com.daquv.quviagent.workspace;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.w3c.dom.Element;
import org.w3c.dom.Node;

/** 워드의 표. 가로로 병합된 칸은 {@code gridSpan} 을 지닌 칸 하나이고, 세로로 병합된 자리에는 빈 칸이 줄마다 있다. */
final class DocxTableEdits extends TableEdits {

    static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    /** 변경 추적의 표시 — 새 줄이 물려받으면 남이 넣은 줄로 보인다. */
    private static final Set<String> TRACKED = Set.of("ins", "del", "moveFrom", "moveTo", "cellIns", "cellDel", "cellMerge",
            "pPrChange", "rPrChange", "trPrChange", "tcPrChange", "tblPrExChange");

    private final List<Element> stories;

    /** @param stories 머리글, 본문, 바닥글의 뿌리 */
    DocxTableEdits(List<Element> stories) {
        super(W);
        this.stories = stories;
    }

    @Override
    List<Element> tables() {
        List<Element> out = new ArrayList<>();
        for (Element story : stories) collect(story, out);
        return out;
    }

    // 글상자 안의 표는 같은 내용이 두 벌(mc:Choice·mc:Fallback)이라 하나만 고치면 어긋난다.
    private void collect(Node from, List<Element> out) {
        for (Node n = from.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (!(n instanceof Element e) || is(e, "txbxContent")) continue;
            if (is(e, "tbl")) out.add(e);
            collect(e, out);
        }
    }

    @Override
    List<Cell> cellsOf(Element row) {
        List<Cell> out = new ArrayList<>();
        int at = count(child(child(row, "trPr"), "gridBefore"), 0);
        for (Element tc : lines(row, "tc")) {
            Element pr = child(tc, "tcPr");
            int span = Math.max(1, count(child(pr, "gridSpan"), 1));
            Element merge = child(pr, "vMerge");
            out.add(new Cell(tc, at, span, merge != null && !"restart".equals(merge.getAttributeNS(W, "val")), false));
            at += span;
        }
        return out;
    }

    @Override
    boolean isHeaderRow(Element table, Element row, int index) {
        return child(child(row, "trPr"), "tblHeader") != null;
    }

    @Override
    String contentThatIsNotText(Element cell) {
        for (String name : List.of("tbl", "drawing", "pict", "object")) {
            if (cell.getElementsByTagNameNS(W, name).getLength() > 0) return "tbl".equals(name) ? "a table" : "a picture";
        }
        return null;
    }

    @Override
    void setText(Element cell, String text) {
        Element first = firstParagraph(cell);
        Element made = paragraphLike(first, cell, text);
        List<Node> old = new ArrayList<>();
        for (Node n = cell.getFirstChild(); n != null; n = n.getNextSibling()) if (!is(n, "tcPr")) old.add(n);
        old.forEach(cell::removeChild);
        cell.appendChild(made);
    }

    @Override
    Element cellLike(Element like, String text) {
        Element tc = make(like, "tc");
        Element pr = child(like, "tcPr");
        if (pr != null) {
            pr = clean((Element) pr.cloneNode(true));
            for (String merge : List.of("gridSpan", "vMerge", "hMerge")) remove(child(pr, merge));
            tc.appendChild(pr);
        }
        tc.appendChild(paragraphLike(firstParagraph(like), like, text));
        return tc;
    }

    private Element firstParagraph(Element cell) {
        return child(cell, "p") != null ? child(cell, "p") : (Element) cell.getElementsByTagNameNS(W, "p").item(0);
    }

    private Element paragraphLike(Element like, Element near, String text) {
        Element p = make(near, "p");
        Element pr = child(like, "pPr");
        if (pr != null) p.appendChild(clean((Element) pr.cloneNode(true)));
        if (text.isEmpty()) return p;
        Element format = null;
        if (like != null) {
            for (int i = 0; format == null && i < like.getElementsByTagNameNS(W, "r").getLength(); i++) {
                Element r = (Element) like.getElementsByTagNameNS(W, "r").item(i);
                if (child(r, "t") != null) format = child(r, "rPr");
            }
        }
        if (format == null) format = child(pr, "rPr");
        Element r = make(near, "r");
        if (format != null) r.appendChild(clean((Element) format.cloneNode(true)));
        String[] lines = text.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) r.appendChild(make(near, "br"));
            Element t = make(near, "t");
            t.setAttributeNS("http://www.w3.org/XML/1998/namespace", "xml:space", "preserve");
            t.appendChild(t.getOwnerDocument().createTextNode(lines[i]));
            r.appendChild(t);
        }
        p.appendChild(r);
        return p;
    }

    private Element clean(Element e) {
        List<Element> gone = new ArrayList<>();
        for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (!(n instanceof Element c)) continue;
            if (W.equals(c.getNamespaceURI()) && TRACKED.contains(c.getLocalName())) gone.add(c);
            else clean(c);
        }
        gone.forEach(e::removeChild);
        return e;
    }

    @Override
    Element rowLike(Element table, int at, Element like, List<Cell> below, Integer own, List<String> texts, String path) {
        Element tr = make(like, "tr");
        for (String name : List.of("tblPrEx", "trPr")) {
            Element pr = child(like, name);
            if (pr != null) tr.appendChild(clean((Element) pr.cloneNode(true)));
        }
        // 머리글 행의 앞에 넣은 줄만 머리글이다.
        if (at > 0 && !isHeaderRow(table, rows(table).get(at - 1), at - 1)) remove(child(child(tr, "trPr"), "tblHeader"));
        List<Cell> above = at > 0 ? cellsOf(rows(table).get(at - 1)) : List.of();
        List<Cell> cells = cellsOf(like);
        if (texts.size() > cells.size()) {
            throw new IllegalArgumentException(path + " has " + texts.size() + " texts for a row of " + cells.size() + " cells");
        }
        for (int i = 0; i < cells.size(); i++) {
            Cell c = cells.get(i);
            Element made = cellLike(c.element(), textAt(texts, i));
            boolean runs = through(below, c.start());
            if (runs && !textAt(texts, i).isEmpty()) throw merged(path, i, texts.get(i));
            if (runs || grows(table, at, above, c, own, textAt(texts, i))) addToCell(made, "vMerge", null);
            if (c.span() > 1) addToCell(made, "gridSpan", c.span());
            tr.appendChild(made);
        }
        return tr;
    }

    // 스키마의 순서: cnfStyle · tcW · gridSpan · vMerge · 나머지
    private void addToCell(Element cell, String name, Integer value) {
        Element pr = child(cell, "tcPr");
        if (pr == null) {
            pr = make(cell, "tcPr");
            cell.insertBefore(pr, cell.getFirstChild());
        }
        Element made = make(cell, name);
        if (value != null) set(made, "val", String.valueOf(value));
        Node before = pr.getFirstChild();
        while (is(before, "cnfStyle") || is(before, "tcW") || before != null && !(before instanceof Element)) before = before.getNextSibling();
        pr.insertBefore(made, before);
    }

    @Override
    void insertColumn(Element table, int at, int like, Integer own, List<String> texts, String path) {
        List<Element> rows = rows(table);
        int width = widthOf(rows);
        List<Element> grid = children(child(table, "tblGrid"), "gridCol");
        boolean whole = grid.size() == width;
        long total = grid.stream().mapToLong(c -> number(c, "w")).sum();
        boolean known = whole && grid.stream().allMatch(c -> number(c, "w") > 0);
        double share = known ? (double) number(grid.get(like), "w") / total : 1.0 / width;
        // 표의 너비를 지킨다 — 그대로 두면 새 열만큼 쪽 밖으로 나간다.
        double keep = 1 / (1 + share);
        if (whole) {
            Element made = (Element) grid.get(like).cloneNode(true);
            if (at < width) grid.get(at).getParentNode().insertBefore(made, grid.get(at));
            else insertAfter(made, grid.get(width - 1));
            if (known) for (Element c : children(child(table, "tblGrid"), "gridCol")) scale(c, keep);
        }
        List<Boolean> endRuns = at == 0 ? List.of() : rows.stream().map(r -> through(cellsOf(r), at - 1)).toList();
        List<Boolean> runs = rows.stream().map(r -> through(cellsOf(r), like)).toList();
        for (int i = 0; i < rows.size(); i++) {
            Element row = rows.get(i);
            List<Cell> cells = cellsOf(row);
            String text = textAt(texts, i);
            int first = cells.isEmpty() ? 0 : cells.get(0).start();
            int end = cells.isEmpty() ? 0 : cells.get(cells.size() - 1).end();
            Cell inside = cells.stream().filter(c -> c.start() < at && at < c.end()).findFirst().orElse(null);
            boolean outside = cells.isEmpty() || at < first || at > end;
            if ((inside != null || outside) && !text.isEmpty()) throw merged(path, i, text);
            Cell ending = cells.stream().filter(c -> c.end() == at).findFirst().orElse(null);
            if (inside == null && grows(ending, endRuns, own, texts, i)) inside = ending;
            if (inside != null) {
                set(child(child(inside.element(), "tcPr"), "gridSpan"), "val", String.valueOf(inside.span() + 1));
                scaleCell(inside.element(), 1 + 1.0 / inside.span());
            } else if (outside) {
                Element gap = child(child(row, "trPr"), at < first ? "gridBefore" : "gridAfter");
                if (gap != null) set(gap, "val", String.valueOf(count(gap, 0) + 1));
            } else {
                Cell left = cells.stream().filter(c -> c.end() == at).findFirst().orElse(null);
                Cell right = cells.stream().filter(c -> c.start() == at).findFirst().orElse(null);
                Cell from = left != null && (like < at || right == null) ? left : right;
                Element made = cellLike(from.element(), text);
                scaleCell(made, 1.0 / from.span());
                if (bound(runs, texts, i)) {
                    addToCell(made, "vMerge", null);
                    if (!runs.get(i)) set(child(child(made, "tcPr"), "vMerge"), "val", "restart");
                }
                if (left != null) insertAfter(made, left.element());
                else right.element().getParentNode().insertBefore(made, right.element());
            }
            for (Cell c : cellsOf(row)) scaleCell(c.element(), keep);
        }
    }

    private void scaleCell(Element cell, double by) {
        Element w = child(child(cell, "tcPr"), "tcW");
        if (w != null && Set.of("dxa", "pct").contains(w.getAttributeNS(W, "type"))) scale(w, by);
    }

    private static void scale(Element e, double by) {
        long now = number(e, "w");
        if (now > 0) set(e, "w", String.valueOf(Math.round(now * by)));
    }

    private static long number(Element e, String attribute) {
        String v = e.getAttributeNS(W, attribute);
        return v.matches("[0-9]{1,9}") ? Long.parseLong(v) : 0;
    }

    private static int count(Element e, int otherwise) {
        String v = e == null ? "" : e.getAttributeNS(W, "val");
        return v.matches("[0-9]{1,4}") ? Integer.parseInt(v) : otherwise;
    }

    private static void set(Element e, String attribute, String value) {
        String prefix = e.getPrefix();
        e.setAttributeNS(W, (prefix == null || prefix.isEmpty() ? "w" : prefix) + ":" + attribute, value);
    }
}
