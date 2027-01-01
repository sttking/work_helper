package com.daquv.quviagent.workspace;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.w3c.dom.Element;
import org.w3c.dom.Node;

/** 파워포인트의 표. 칸이 격자의 자리마다 하나씩 있고, 병합에 가려진 자리는 {@code hMerge}·{@code vMerge} 를 지닌다. */
final class SlideTableEdits extends TableEdits {

    static final String A = "http://schemas.openxmlformats.org/drawingml/2006/main";
    private static final String P = "http://schemas.openxmlformats.org/presentationml/2006/main";
    private static final List<String> MERGES = List.of("gridSpan", "rowSpan", "hMerge", "vMerge");
    private static final double EMU_PER_MM = 36_000;

    private final List<Element> slides;
    private final long slideHeight;

    /** @param slideHeight EMU */
    SlideTableEdits(List<Element> slides, long slideHeight) {
        super(A);
        this.slides = slides;
        this.slideHeight = slideHeight;
    }

    @Override
    List<Element> tables() {
        List<Element> out = new ArrayList<>();
        for (Element slide : slides) {
            for (int i = 0; i < slide.getElementsByTagNameNS(A, "tbl").getLength(); i++) out.add((Element) slide.getElementsByTagNameNS(A, "tbl").item(i));
        }
        return out;
    }

    @Override
    List<Cell> cellsOf(Element row) {
        List<Cell> out = new ArrayList<>();
        List<Element> cells = children(row, "tc");
        for (int i = 0; i < cells.size(); i++) {
            Element c = cells.get(i);
            boolean beside = on(c, "hMerge");
            out.add(new Cell(c, i, beside ? 1 : Math.min(span(c, "gridSpan"), cells.size() - i), on(c, "vMerge"), beside));
        }
        return out;
    }

    @Override
    boolean isHeaderRow(Element table, Element row, int index) {
        Element pr = child(table, "tblPr");
        return index == 0 && pr != null && on(pr, "firstRow");
    }

    @Override
    String contentThatIsNotText(Element cell) {
        return null;
    }

    @Override
    void setText(Element cell, String text) {
        Element body = child(cell, "txBody");
        if (body == null) {
            body = make(cell, "txBody");
            body.appendChild(make(cell, "bodyPr"));
            body.appendChild(make(cell, "p"));
            cell.insertBefore(body, cell.getFirstChild());
        }
        List<Element> paragraphs = children(body, "p");
        for (int i = 1; i < paragraphs.size(); i++) body.removeChild(paragraphs.get(i));
        Element p = paragraphs.get(0);
        Element end = child(p, "endParaRPr");
        Element format = null;
        for (Element r : children(p, "r")) if (format == null) format = child(r, "rPr");
        if (format == null) format = end;
        List<Node> old = new ArrayList<>();
        for (Node n = p.getFirstChild(); n != null; n = n.getNextSibling()) if (!is(n, "pPr") && !is(n, "endParaRPr")) old.add(n);
        old.forEach(p::removeChild);
        if (end == null && format != null) {
            end = renamed(format, "endParaRPr");
            p.appendChild(end);
        }
        if (text.isEmpty()) return;
        String[] lines = text.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) p.insertBefore(withFormat(make(cell, "br"), format), end);
            Element r = withFormat(make(cell, "r"), format);
            Element t = make(cell, "t");
            t.appendChild(t.getOwnerDocument().createTextNode(lines[i]));
            r.appendChild(t);
            p.insertBefore(r, end);
        }
    }

    private Element withFormat(Element to, Element format) {
        if (format != null) to.appendChild(renamed(format, "rPr"));
        return to;
    }

    private Element renamed(Element from, String name) {
        Element made = make(from, name);
        for (int i = 0; i < from.getAttributes().getLength(); i++) {
            Node a = from.getAttributes().item(i);
            // xmlbeans 의 DOM 은 네임스페이스가 없는 속성에 null 이 아니라 빈 글을 준다.
            if (a.getNamespaceURI() == null || a.getNamespaceURI().isEmpty()) made.setAttribute(a.getNodeName(), a.getNodeValue());
        }
        for (Node n = from.getFirstChild(); n != null; n = n.getNextSibling()) made.appendChild(n.cloneNode(true));
        return made;
    }

    @Override
    Element cellLike(Element like, String text) {
        Element made = (Element) like.cloneNode(true);
        MERGES.forEach(made::removeAttribute);
        setText(made, text);
        return made;
    }

    @Override
    Element rowLike(Element table, int at, Element like, List<Cell> below, Integer own, List<String> texts, String path) {
        Element tr = make(like, "tr");
        tr.setAttribute("h", like.getAttribute("h"));
        List<Element> cells = children(like, "tc");
        if (texts.size() > cells.size()) {
            throw new IllegalArgumentException(path + " has " + texts.size() + " texts for a row of " + cells.size() + " cells");
        }
        List<Element> rows = rows(table);
        List<Cell> above = at > 0 ? cellsOf(rows.get(at - 1)) : List.of();
        List<Cell> shapes = cellsOf(like);
        boolean[] covered = new boolean[cells.size()];
        for (int i = 0; i < cells.size(); i++) {
            // 가로로도 병합된 칸은 첫 자리를 따른다.
            boolean grows = shapes.get(i).beside() ? i > 0 && covered[i - 1] && !(i < below.size() && below.get(i).through())
                    : grows(table, at, above, shapes.get(i), own, textAt(texts, i));
            boolean runs = grows || i < below.size() && below.get(i).through();
            covered[i] = runs;
            Element shape = grows ? above.get(i).element() : runs ? below.get(i).element() : cells.get(i);
            Element made = cellLike(cells.get(i), textAt(texts, i));
            for (String merge : runs ? List.of("gridSpan", "hMerge", "vMerge") : List.of("gridSpan", "hMerge")) {
                if (shape.hasAttribute(merge)) made.setAttribute(merge, shape.getAttribute(merge));
            }
            if ((runs || on(made, "hMerge")) && !textAt(texts, i).isEmpty()) throw merged(path, i, texts.get(i));
            tr.appendChild(made);
        }
        for (int i = 0; i < covered.length; i++) {
            if (!covered[i]) continue;
            for (int r = at - 1; r >= 0; r--) {
                Element lead = children(rows.get(r), "tc").get(i);
                if (on(lead, "vMerge")) continue;
                lead.setAttribute("rowSpan", String.valueOf(span(lead, "rowSpan") + 1));
                break;
            }
        }
        return tr;
    }

    @Override
    void afterRow(Element table, Element row, Map<String, Object> report) {
        Node frame = table;
        while (frame != null && !("graphicFrame".equals(frame.getLocalName()) && P.equals(frame.getNamespaceURI()))) frame = frame.getParentNode();
        if (frame == null) return;
        Element at = null;
        for (Node n = frame.getFirstChild(); n != null; n = n.getNextSibling()) if ("xfrm".equals(n.getLocalName())) at = (Element) n;
        Element size = child(at, "ext");
        if (size == null) return;
        long height = number(size, "cy") + number(row, "h");
        size.setAttribute("cy", String.valueOf(height));
        // 묶음 안의 자리는 슬라이드의 자리가 아니다.
        if ("grpSp".equals(frame.getParentNode().getLocalName())) return;
        long over = number(child(at, "off"), "y") + height - slideHeight;
        if (over > 0) report.put("belowSlideMm", Math.round(over / EMU_PER_MM * 10) / 10.0);
    }

    @Override
    void insertColumn(Element table, int at, int like, Integer own, List<String> texts, String path) {
        List<Element> rows = rows(table);
        List<Boolean> endRuns = at == 0 ? List.of() : rows.stream().map(r -> through(cellsOf(r), at - 1)).toList();
        List<Boolean> runs = rows.stream().map(r -> through(cellsOf(r), like)).toList();
        for (int i = 0; i < rows.size(); i++) {
            List<Element> cells = children(rows.get(i), "tc");
            String text = textAt(texts, i);
            Element made;
            Cell ending = cellsOf(rows.get(i)).stream().filter(c -> c.end() == at && !c.beside()).findFirst().orElse(null);
            boolean grows = grows(ending, endRuns, own, texts, i);
            if (grows || at < cells.size() && on(cells.get(at), "hMerge")) {
                Element covers = cells.get(grows ? at - 1 : at);
                if (!text.isEmpty()) throw merged(path, i, text);
                int lead = at - 1;
                while (lead > 0 && on(cells.get(lead), "hMerge")) lead--;
                cells.get(lead).setAttribute("gridSpan", String.valueOf(span(cells.get(lead), "gridSpan") + 1));
                made = cellLike(covers, "");
                for (String merge : List.of("hMerge", "vMerge", "rowSpan")) {
                    if (covers.hasAttribute(merge)) made.setAttribute(merge, covers.getAttribute(merge));
                }
            } else {
                int lead = like;
                while (lead > 0 && on(cells.get(lead), "hMerge")) lead--;
                Element from = cells.get(lead);
                made = cellLike(from, text);
                if (bound(runs, texts, i)) {
                    for (String merge : List.of("vMerge", "rowSpan")) if (from.hasAttribute(merge)) made.setAttribute(merge, from.getAttribute(merge));
                }
            }
            rows.get(i).insertBefore(made, at < cells.size() ? cells.get(at) : cells.get(cells.size() - 1).getNextSibling());
        }
        List<Element> grid = children(child(table, "tblGrid"), "gridCol");
        long total = grid.stream().mapToLong(c -> number(c, "w")).sum();
        Element made = make(grid.get(like), "gridCol");
        made.setAttribute("w", grid.get(like).getAttribute("w"));
        grid.get(0).getParentNode().insertBefore(made, at < grid.size() ? grid.get(at) : grid.get(grid.size() - 1).getNextSibling());
        double keep = total == 0 ? 1 : (double) total / (total + number(made, "w"));
        for (Element c : children(child(table, "tblGrid"), "gridCol")) c.setAttribute("w", String.valueOf(Math.round(number(c, "w") * keep)));
    }

    private static boolean on(Element e, String name) {
        return e.getAttribute(name).equals("1") || e.getAttribute(name).equals("true");
    }

    private static int span(Element cell, String name) {
        return (int) Math.max(1, number(cell, name));
    }

    private static long number(Element e, String name) {
        String v = e == null ? "" : e.getAttribute(name);
        return v.matches("-?[0-9]{1,12}") ? Long.parseLong(v) : 0;
    }
}
