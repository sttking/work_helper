package com.daquv.quviagent.workspace;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

import org.w3c.dom.Element;
import org.w3c.dom.Text;

/**
 * 한글(hwpx)의 표. 칸은 제 자리({@code cellAddr})와 크기({@code cellSpan})를 지니고, 병합된 칸이 덮는 자리에는 요소가 없다 — 덮인 자리는
 * 그 칸을 {@code through} 로 다시 보여 준다.
 */
final class HwpxTableEdits extends TableEdits {

    private static final List<String> OBJECTS = List.of("tbl", "pic", "container", "ole", "equation", "video", "chart", "rect", "ellipse",
            "polygon", "curve", "arc", "line", "textart");

    private final List<Element> sections;

    HwpxTableEdits(List<Element> sections) {
        super(HwpxTemplate.HP);
        this.sections = sections;
    }

    @Override
    List<Element> tables() {
        List<Element> out = new ArrayList<>();
        for (Element section : sections) {
            var found = section.getElementsByTagNameNS(HwpxTemplate.HP, "tbl");
            for (int i = 0; i < found.getLength(); i++) out.add((Element) found.item(i));
        }
        return out;
    }

    @Override
    List<Cell> cellsOf(Element row) {
        List<Element> rows = rows((Element) row.getParentNode());
        int at = rows.indexOf(row);
        List<Cell> out = new ArrayList<>();
        for (int r = 0; r <= at; r++) {
            for (Element tc : children(rows.get(r), "tc")) {
                if (r + down(tc) > at) out.add(new Cell(tc, column(tc), across(tc), r < at, false));
            }
        }
        out.sort(Comparator.comparingInt(Cell::start));
        return out;
    }

    @Override
    boolean isHeaderRow(Element table, Element row, int index) {
        return children(row, "tc").stream().anyMatch(tc -> "1".equals(tc.getAttribute("header")));
    }

    @Override
    String contentThatIsNotText(Element cell) {
        for (String name : OBJECTS) {
            if (cell.getElementsByTagNameNS(HwpxTemplate.HP, name).getLength() > 0) return "tbl".equals(name) ? "a table" : "a picture or a drawing";
        }
        return null;
    }

    @Override
    void setText(Element cell, String text) {
        Element body = child(cell, "subList");
        Element first = child(body, "p");
        if (first == null) throw new IllegalArgumentException("a cell of the template's table has no paragraph to write into");
        Element format = null;
        for (Element run : children(first, "run")) {
            if (format == null || !hasText(format) && hasText(run)) format = run;
        }
        Element p = (Element) first.cloneNode(false);
        Element run = make(first, "run");
        run.setAttribute("charPrIDRef", format == null ? "0" : format.getAttribute("charPrIDRef"));
        Element t = make(first, "t");
        t.appendChild(t.getOwnerDocument().createTextNode(HwpxTemplate.written(text)));
        run.appendChild(t);
        p.appendChild(run);
        while (body.getFirstChild() != null) body.removeChild(body.getFirstChild());
        body.appendChild(p);
        HwpxTemplate.breakLines((Text) t.getFirstChild());
        HwpxTemplate.forgetLayout(cell);
    }

    private boolean hasText(Element run) {
        return children(run, "t").stream().anyMatch(t -> !t.getTextContent().isBlank());
    }

    @Override
    Element cellLike(Element like, String text) {
        Element made = (Element) like.cloneNode(true);
        // 칸의 이름은 문서에 하나여야 하는 누름틀의 이름이다.
        if (made.hasAttribute("name")) made.setAttribute("name", "");
        set(made, "cellSpan", "colSpan", 1);
        set(made, "cellSpan", "rowSpan", 1);
        set(made, "cellSz", "height", height(like));
        setText(made, text);
        return made;
    }

    @Override
    Element rowLike(Element table, int at, Element like, List<Cell> below, Integer own, List<String> texts, String path) {
        List<Element> rows = rows(table);
        List<Cell> above = at > 0 ? cellsOf(rows.get(at - 1)) : List.of();
        List<Cell> cells = cellsOf(like);
        if (texts.size() > cells.size()) {
            throw new IllegalArgumentException(path + " has " + texts.size() + " texts for a row of " + cells.size() + " cells");
        }
        // 머리글 행의 앞에 넣은 줄만 머리글이다.
        boolean heading = isHeaderRow(table, like, rows.indexOf(like)) && (at == 0 || isHeaderRow(table, rows.get(at - 1), at - 1));
        long high = cells.stream().mapToLong(c -> height(c.element())).max().orElse(0);
        Element tr = (Element) like.cloneNode(false);
        Set<Element> grow = Collections.newSetFromMap(new IdentityHashMap<>());
        for (int i = 0; i < cells.size(); i++) {
            Cell c = cells.get(i);
            String text = textAt(texts, i);
            boolean runs = through(below, c.start());
            if (runs && !text.isEmpty()) throw merged(path, i, text);
            if (runs || grows(table, at, above, c, own, text)) {
                grow.add(at(runs ? below : above, c.start()).element());
                continue;
            }
            Element made = cellLike(c.element(), text);
            if (made.hasAttribute("header")) made.setAttribute("header", heading ? "1" : "0");
            set(made, "cellAddr", "colAddr", c.start());
            set(made, "cellAddr", "rowAddr", at);
            set(made, "cellSpan", "colSpan", c.span());
            tr.appendChild(made);
        }
        for (Element cell : grow) {
            set(cell, "cellSpan", "rowSpan", down(cell) + 1);
            set(cell, "cellSz", "height", number(child(cell, "cellSz"), "height") + high);
        }
        for (Element row : rows.subList(at, rows.size())) {
            for (Element tc : children(row, "tc")) set(tc, "cellAddr", "rowAddr", number(child(tc, "cellAddr"), "rowAddr") + 1);
        }
        moveZones(table, "RowAddr", at);
        table.setAttribute("rowCnt", String.valueOf(rows.size() + 1));
        set(table, "sz", "height", number(child(table, "sz"), "height") + high);
        HwpxTemplate.forgetLayout(table);
        return tr;
    }

    private record Added(Element row, Element cell) {}

    @Override
    void insertColumn(Element table, int at, int like, Integer own, List<String> texts, String path) {
        List<Element> rows = rows(table);
        long[] widths = widths(table, rows);
        List<Boolean> endRuns = at == 0 ? List.of() : rows.stream().map(r -> through(cellsOf(r), at - 1)).toList();
        List<Boolean> runs = rows.stream().map(r -> through(cellsOf(r), like)).toList();
        Set<Element> grow = Collections.newSetFromMap(new IdentityHashMap<>());
        List<Added> added = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            List<Cell> cells = cellsOf(rows.get(i));
            String text = textAt(texts, i);
            Cell inside = cells.stream().filter(c -> c.start() < at && at < c.end()).findFirst().orElse(null);
            Cell left = cells.stream().filter(c -> c.end() == at).findFirst().orElse(null);
            Cell right = cells.stream().filter(c -> c.start() == at).findFirst().orElse(null);
            if ((inside != null || left == null && right == null) && !text.isEmpty()) throw merged(path, i, text);
            if (inside == null && grows(left, endRuns, own, texts, i)) inside = left;
            if (inside != null) {
                grow.add(inside.element());
            } else if (left != null || right != null) {
                if (runs.get(i) && bound(runs, texts, i)) {
                    Element lead = added.get(added.size() - 1).cell();
                    set(lead, "cellSpan", "rowSpan", down(lead) + 1);
                    continue;
                }
                Cell from = left != null && (like < at || right == null) ? left : right;
                Element made = cellLike(from.element(), text);
                set(made, "cellAddr", "colAddr", at);
                set(made, "cellAddr", "rowAddr", i);
                added.add(new Added(rows.get(i), made));
            }
        }
        for (Element row : rows) {
            for (Element tc : children(row, "tc")) if (column(tc) >= at) set(tc, "cellAddr", "colAddr", column(tc) + 1);
        }
        grow.forEach(cell -> set(cell, "cellSpan", "colSpan", across(cell) + 1));
        for (Added a : added) {
            Element next = children(a.row(), "tc").stream().filter(tc -> column(tc) > at).findFirst().orElse(null);
            a.row().insertBefore(a.cell(), next);
        }
        long[] now = withColumn(widths, at, like);
        for (Element row : rows) {
            for (Element tc : children(row, "tc")) {
                int from = Math.min(column(tc), now.length);
                set(tc, "cellSz", "width", Arrays.stream(now, from, Math.min(from + across(tc), now.length)).sum());
            }
        }
        moveZones(table, "ColAddr", at);
        table.setAttribute("colCnt", String.valueOf(now.length));
        HwpxTemplate.forgetLayout(table);
    }

    // 표의 너비를 지킨다 — 그대로 두면 새 열만큼 쪽 밖으로 나간다.
    private static long[] withColumn(long[] widths, int at, int like) {
        long total = Arrays.stream(widths).sum();
        long[] now = new long[widths.length + 1];
        for (int i = 0; i < now.length; i++) now[i] = i < at ? widths[i] : i == at ? widths[like] : widths[i - 1];
        long wide = total + widths[like];
        long given = 0;
        for (int i = 0; i < now.length; i++) {
            now[i] = i == now.length - 1 ? total - given : now[i] * total / Math.max(1, wide);
            given += now[i];
        }
        return now;
    }

    /** 열마다의 너비 — 병합되지 않은 칸이 말하고, 그런 칸이 없는 열은 남은 너비를 나눈다. */
    private long[] widths(Element table, List<Element> rows) {
        long[] out = new long[widthOf(rows)];
        for (Element row : rows) {
            for (Element tc : children(row, "tc")) if (across(tc) == 1 && out[column(tc)] == 0) out[column(tc)] = number(child(tc, "cellSz"), "width");
        }
        long unknown = Arrays.stream(out).filter(w -> w == 0).count();
        if (unknown > 0) {
            long rest = Math.max(unknown, number(child(table, "sz"), "width") - Arrays.stream(out).sum());
            for (int i = 0; i < out.length; i++) if (out[i] == 0) out[i] = rest / unknown;
        }
        return out;
    }

    /** 칸 여럿을 묶어 칠한 자리도 새 줄만큼 옮긴다. */
    private void moveZones(Element table, String axis, int at) {
        for (Element zone : children(child(table, "cellzoneList"), "cellzone")) {
            for (String edge : List.of("start", "end")) {
                long now = number(zone, edge + axis);
                if (now >= at) zone.setAttribute(edge + axis, String.valueOf(now + 1));
            }
        }
    }

    private long height(Element cell) {
        return number(child(cell, "cellSz"), "height") / down(cell);
    }

    private int column(Element cell) {
        return (int) number(child(cell, "cellAddr"), "colAddr");
    }

    private int across(Element cell) {
        return (int) Math.max(1, number(child(cell, "cellSpan"), "colSpan"));
    }

    private int down(Element cell) {
        return (int) Math.max(1, number(child(cell, "cellSpan"), "rowSpan"));
    }

    private void set(Element parent, String name, String attribute, long value) {
        Element e = child(parent, name);
        if (e != null) e.setAttribute(attribute, String.valueOf(value));
    }

    private static long number(Element e, String attribute) {
        String v = e == null ? "" : e.getAttribute(attribute);
        return v.matches("[0-9]{1,9}") ? Long.parseLong(v) : 0;
    }
}
