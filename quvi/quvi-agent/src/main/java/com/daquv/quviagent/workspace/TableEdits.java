package com.daquv.quviagent.workspace;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * 워드·파워포인트·한글의 표에 행·열을 넣고 칸 하나의 글을 바꾼다. 자리는 칸의 글로 가리킨다 — agent 가 보는 것은 뽑은 글뿐이라 표의 번호를
 * 모른다. 모든 자리를 고치기 전의 문서에서 먼저 찾으므로 앞 고침이 뒤 고침의 자리를 흔들지 않는다.
 *
 * <p>새 줄은 곁 줄의 서식을 받고, 그 자리를 지나는 병합은 넓어지며, 표의 너비는 그대로다. 합계 같은 다른 칸의 값은 바꾸지 않는다.
 */
abstract class TableEdits {

    static final String INSERT_ROW = "insert_row";
    static final String INSERT_COLUMN = "insert_column";
    static final String SET_CELL = "set_cell";

    /**
     * 표의 칸 하나.
     *
     * @param start   격자의 열(0부터)
     * @param span    차지하는 열 수
     * @param through 위 칸에서 세로로 이어지는 자리
     * @param beside  왼쪽 칸에서 가로로 이어지는 자리(pptx 는 그런 자리에도 요소가 있다)
     */
    record Cell(Element element, int start, int span, boolean through, boolean beside) {
        int end() {
            return start + span;
        }
    }

    private record Target(Element table, Element cell) {}

    private final String cellNamespace;
    /** 같은 자리에 이미 넣은 줄 수 — 뒤에 넣은 것이 뒤에 선다. */
    private final Map<Element, Map<String, Integer>> alreadyAfter = new IdentityHashMap<>();
    /** 지금 고침에서, 끝에 넣은 줄까지 자란 병합된 칸들의 글. */
    private final Set<String> grown = new LinkedHashSet<>();

    TableEdits(String cellNamespace) {
        this.cellNamespace = cellNamespace;
    }

    /** 문서의 표들, 읽는 순서로. */
    abstract List<Element> tables();

    abstract List<Cell> cellsOf(Element row);

    /** {@code like} 의 서식을 받은, 병합되지 않은 칸. */
    abstract Element cellLike(Element like, String text);

    abstract void setText(Element cell, String text);

    /** 글로 바꾸면 잃을 것(그림·표)의 이름, 없으면 null. */
    abstract String contentThatIsNotText(Element cell);

    abstract boolean isHeaderRow(Element table, Element row, int index);

    /**
     * @param below 아래 행의 칸들, 맨 끝에 넣으면 비었다
     * @param own   가리킨 칸의 열. 바로 위에서 끝나는 세로 병합은 글이 없는 자리에서 새 행까지 자라지만({@link #grows}), 이 열의 것은 그러지
     *              않는다. 자라게 하지 않을 때는 null
     */
    abstract Element rowLike(Element table, int at, Element like, List<Cell> below, Integer own, List<String> texts, String path);

    /** @param own 가리킨 칸의 행. {@link #rowLike} 의 것과 같은 뜻으로, 바로 왼쪽에서 끝나는 가로 병합에 쓴다 */
    abstract void insertColumn(Element table, int at, int like, Integer own, List<String> texts, String path);

    /** 넣은 뒤에 알릴 것을 더한다. */
    void afterRow(Element table, Element row, Map<String, Object> report) {}

    /** 모든 자리를 찾아 둔다 — 문서를 바꾸기 전에 부른다. */
    final Runnable prepare(List<WriteFileArgs.TableEdit> edits, List<Map<String, Object>> report) {
        List<Element> tables = tables();
        List<Target> targets = new ArrayList<>();
        for (int i = 0; i < edits.size(); i++) targets.add(find(tables, edits.get(i), "tableEdits[" + i + "]"));
        return () -> {
            for (int i = 0; i < edits.size(); i++) report.add(apply(edits.get(i), targets.get(i), "tableEdits[" + i + "]"));
        };
    }

    private Target find(List<Element> tables, WriteFileArgs.TableEdit edit, String path) {
        if (edit == null || edit.op() == null || !Set.of(INSERT_ROW, INSERT_COLUMN, SET_CELL).contains(edit.op())) {
            throw new IllegalArgumentException(path + ".op must be insert_row, insert_column or set_cell");
        }
        String wanted = edit.cell() == null ? "" : plain(edit.cell());
        if (wanted.isEmpty()) {
            throw new IllegalArgumentException(path + " needs cell — the whole text of a table cell as the template's .md shows it");
        }
        if (SET_CELL.equals(edit.op()) && edit.text() == null) throw new IllegalArgumentException(path + " needs text");
        if (!SET_CELL.equals(edit.op()) && edit.side() != null && !Set.of("before", "after").contains(edit.side())) {
            throw new IllegalArgumentException(path + ".side must be before or after");
        }
        List<Target> found = new ArrayList<>();
        for (Element table : tables) {
            for (Element row : rows(table)) {
                for (Cell c : cellsOf(row)) {
                    if (!c.through() && !c.beside() && wanted.equals(plain(textOf(c.element())))) found.add(new Target(table, c.element()));
                }
            }
        }
        if (found.isEmpty()) {
            throw new IllegalArgumentException(path + ": no table cell reads '" + edit.cell() + "' as a whole — " + (tables.isEmpty()
                    ? "the template has no table" : "the tables begin with " + tables.stream().limit(10).map(this::firstRow).toList()));
        }
        if (found.size() > 1 && edit.nth() == null) {
            throw new IllegalArgumentException(path + ": " + found.size() + " table cells read '" + edit.cell() + "' — name one with nth (from 1), or "
                    + "use another cell and right/down; their rows: " + found.stream().limit(10).map(t -> rowText((Element) rowOf(t.cell()))).toList());
        }
        int nth = edit.nth() == null ? 1 : edit.nth();
        if (nth < 1 || nth > found.size()) {
            throw new IllegalArgumentException(path + ".nth is 1 to " + found.size() + " for '" + edit.cell() + "'");
        }
        Target at = found.get(nth - 1);
        return new Target(at.table(), moved(at, edit.right() == null ? 0 : edit.right(), edit.down() == null ? 0 : edit.down(), path));
    }

    private Element moved(Target from, int right, int down, String path) {
        List<Element> rows = rows(from.table());
        int row = rows.indexOf(rowOf(from.cell())) + down;
        int column = placeOf(from.cell()).start();
        List<Cell> cells = row < 0 || row >= rows.size() ? List.of() : cellsOf(rows.get(row)).stream().filter(c -> !c.beside()).toList();
        int at = -1;
        for (int i = 0; i < cells.size(); i++) if (cells.get(i).start() <= column && column < cells.get(i).end()) at = i;
        if (at < 0 || at + right < 0 || at + right >= cells.size()) {
            throw new IllegalArgumentException(path + ": right " + right + ", down " + down + " leaves the table");
        }
        Cell to = cells.get(at + right);
        // 병합된 자리는 글이 있는 첫 칸이 대표한다.
        while (to.through() && row > 0) {
            Cell above = at(cellsOf(rows.get(--row)), to.start());
            if (above == null) break;
            to = above;
        }
        return to.element();
    }

    private Map<String, Object> apply(WriteFileArgs.TableEdit edit, Target target, String path) {
        Map<String, Object> done = new LinkedHashMap<>();
        done.put("op", edit.op());
        if (SET_CELL.equals(edit.op())) {
            String held = contentThatIsNotText(target.cell());
            if (held != null) throw new IllegalArgumentException(path + ": that cell holds " + held + ", which its text would replace");
            done.put("was", textOf(target.cell()).strip());
            setText(target.cell(), edit.text());
            return done;
        }
        boolean row = INSERT_ROW.equals(edit.op());
        boolean after = !"before".equals(edit.side());
        List<List<String>> lines = edit.lines() == null || edit.lines().isEmpty() ? List.of(List.of()) : edit.lines();
        grown.clear();
        int before = after ? alreadyAfter.getOrDefault(target.cell(), Map.of()).getOrDefault(edit.op(), 0) : 0;
        for (int i = 0; i < lines.size(); i++) {
            List<String> texts = lines.get(i) == null ? List.of() : lines.get(i);
            String line = path + ".lines[" + i + "]";
            if (row) insertRow(target, after, before + i, texts, line, done);
            else insertColumn(target, after, before + i, texts, line);
        }
        if (after) alreadyAfter.computeIfAbsent(target.cell(), c -> new LinkedHashMap<>()).merge(edit.op(), lines.size(), Integer::sum);
        done.put("inserted", lines.size());
        if (!grown.isEmpty()) done.put("mergedCellsGrown", List.copyOf(grown));
        List<Element> rows = rows(target.table());
        done.put("tableNow", rows.size() + " rows, " + widthOf(rows) + " columns");
        return done;
    }

    private void insertRow(Target target, boolean after, int past, List<String> texts, String path, Map<String, Object> report) {
        List<Element> rows = rows(target.table());
        int own = rows.indexOf(rowOf(target.cell()));
        int last = own;
        // 세로로 병합된 칸의 다음은 병합이 끝난 다음이다.
        int column = placeOf(target.cell()).start();
        while (after && last + 1 < rows.size() && through(cellsOf(rows.get(last + 1)), column)) last++;
        int at = after ? last + 1 + past : own;
        // 머리글 행 다음은 본문이다 — 본문의 서식을 받는다.
        int like = !after ? own : isHeaderRow(target.table(), rows.get(last), last) && at < rows.size() ? at : last;
        List<Cell> below = at < rows.size() ? cellsOf(rows.get(at)) : List.of();
        Element made = rowLike(target.table(), at, rows.get(like), below, after && like == last ? column : null, texts, path);
        if (at < rows.size()) rows.get(at).getParentNode().insertBefore(made, rows.get(at));
        else insertAfter(made, rows.get(rows.size() - 1));
        afterRow(target.table(), made, report);
    }

    private void insertColumn(Target target, boolean after, int past, List<String> texts, String path) {
        Cell c = placeOf(target.cell());
        int rows = rows(target.table()).size();
        if (texts.size() > rows) {
            throw new IllegalArgumentException(path + " has " + texts.size() + " texts for " + rows + " rows");
        }
        insertColumn(target.table(), after ? c.end() + past : c.start(), after ? c.end() - 1 : c.start(),
                after ? rows(target.table()).indexOf(rowOf(target.cell())) : null, texts, path);
    }

    // ===== 표를 읽기 =====

    final List<Element> rows(Element table) {
        return lines(table, "tr");
    }

    /** 콘텐츠 컨트롤에 싸인 줄도 표의 줄이다. */
    final List<Element> lines(Element parent, String name) {
        List<Element> out = new ArrayList<>();
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (!(n instanceof Element e)) continue;
            if (is(e, name)) out.add(e);
            else if (is(e, "sdt") || is(e, "sdtContent") || is(e, "customXml")) out.addAll(lines(e, name));
        }
        return out;
    }

    final boolean is(Node n, String name) {
        return n instanceof Element e && name.equals(e.getLocalName()) && cellNamespace.equals(e.getNamespaceURI());
    }

    final Element child(Element parent, String name) {
        for (Node n = parent == null ? null : parent.getFirstChild(); n != null; n = n.getNextSibling()) if (is(n, name)) return (Element) n;
        return null;
    }

    final List<Element> children(Element parent, String name) {
        List<Element> out = new ArrayList<>();
        for (Node n = parent == null ? null : parent.getFirstChild(); n != null; n = n.getNextSibling()) if (is(n, name)) out.add((Element) n);
        return out;
    }

    final Element make(Element near, String name) {
        String prefix = near.getPrefix();
        return near.getOwnerDocument().createElementNS(cellNamespace, prefix == null || prefix.isEmpty() ? name : prefix + ":" + name);
    }

    static void insertAfter(Element made, Element before) {
        before.getParentNode().insertBefore(made, before.getNextSibling());
    }

    static void remove(Element e) {
        if (e != null) e.getParentNode().removeChild(e);
    }

    static Cell at(List<Cell> cells, int column) {
        return cells.stream().filter(c -> c.start() <= column && column < c.end()).findFirst().orElse(null);
    }

    static boolean through(List<Cell> cells, int column) {
        Cell c = at(cells, column);
        return c != null && c.through();
    }

    /**
     * 새 열의 {@code i} 번째 줄이 곁 칸의 세로 병합을 따르는가. 병합된 줄들 가운데 첫 줄에만 글을 주었으면(두 줄짜리 머리글) 따르고, 줄마다 글을
     * 주었거나 비워 두면 줄마다 칸이 선다.
     *
     * @param runs 줄마다, 곁 칸이 위에서 이어지는 자리인가
     */
    static boolean bound(List<Boolean> runs, List<String> texts, int i) {
        int lead = i;
        while (lead > 0 && runs.get(lead)) lead--;
        int end = lead;
        while (end + 1 < runs.size() && runs.get(end + 1)) end++;
        if (end == lead || textAt(texts, lead).isEmpty()) return false;
        for (int r = lead + 1; r <= end; r++) if (!textAt(texts, r).isEmpty()) return false;
        return true;
    }

    /**
     * 새 행의 자리 {@code c} 에서, 바로 위에서 끝나는 세로 병합이 자라는가 — 묶음의 마지막 줄 뒤에 넣은 줄은 글을 따로 주지 않는 한 그 묶음의
     * 줄이다.
     *
     * @param above 위 행의 칸들
     */
    final boolean grows(Element table, int at, List<Cell> above, Cell c, Integer own, String text) {
        Cell up = at(above, c.start());
        if (own == null || up == null || !up.through() || up.start() != c.start() || up.span() != c.span()
                || up.start() <= own && own < up.end() || !text.isEmpty()) {
            return false;
        }
        List<Element> rows = rows(table);
        for (int r = at - 1; r >= 0; r--) {
            Cell lead = at(cellsOf(rows.get(r)), c.start());
            if (lead == null || lead.through()) continue;
            grown.add(plain(textOf(lead.element())));
            break;
        }
        return true;
    }

    /**
     * 새 열의 {@code i} 번째 줄에서, 바로 왼쪽에서 끝나는 가로 병합 {@code left} 가 자라는가. 여러 줄에 걸친 병합은 그 줄들에 글이 하나도 없어야
     * 자란다.
     *
     * @param runs 줄마다, 왼쪽 칸이 위에서 이어지는 자리인가
     */
    final boolean grows(Cell left, List<Boolean> runs, Integer own, List<String> texts, int i) {
        if (own == null || left == null || left.span() < 2) return false;
        int lead = i;
        while (lead > 0 && runs.get(lead)) lead--;
        int end = lead;
        while (end + 1 < runs.size() && runs.get(end + 1)) end++;
        if (lead <= own && own <= end) return false;
        for (int r = lead; r <= end; r++) if (!textAt(texts, r).isEmpty()) return false;
        if (i == lead) grown.add(plain(textOf(left.element())));
        return true;
    }

    static String textAt(List<String> texts, int i) {
        return i < texts.size() && texts.get(i) != null ? texts.get(i) : "";
    }

    static IllegalArgumentException merged(String path, int i, String text) {
        return new IllegalArgumentException(path + "[" + i + "]: a merged cell runs through there, so there is no new cell for '" + text
                + "' — leave it \"\"");
    }

    private Node rowOf(Node cell) {
        Node n = cell.getParentNode();
        while (!is(n, "tr")) n = n.getParentNode();
        return n;
    }

    private Cell placeOf(Element cell) {
        return cellsOf((Element) rowOf(cell)).stream().filter(c -> c.element() == cell).findFirst().orElseThrow();
    }

    final int widthOf(List<Element> rows) {
        return rows.stream().map(this::cellsOf).mapToInt(c -> c.isEmpty() ? 0 : c.get(c.size() - 1).end()).max().orElse(0);
    }

    private String firstRow(Element table) {
        List<Element> rows = rows(table);
        return rows.isEmpty() ? "" : rowText(rows.get(0));
    }

    private String rowText(Element row) {
        String all = String.join(" | ", cellsOf(row).stream().filter(c -> !c.beside()).map(c -> plain(textOf(c.element()))).toList());
        return all.length() > 80 ? all.substring(0, 80) + "…" : all;
    }

    private static String plain(String text) {
        return text.replaceAll("[\\s\\u00a0]+", " ").strip();
    }

    /** 칸의 글, 안에 든 표의 글은 빼고. */
    final String textOf(Element cell) {
        StringBuilder out = new StringBuilder();
        read(cell, out);
        return out.toString();
    }

    private void read(Node from, StringBuilder out) {
        for (Node n = from.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (!(n instanceof Element e) || is(e, "tbl") || "Fallback".equals(e.getLocalName())) continue;
            if (is(e, "t")) {
                // POI 가 연 문서의 DOM 에는 getTextContent 가 없다.
                for (Node t = e.getFirstChild(); t != null; t = t.getNextSibling()) {
                    if (t.getNodeType() == Node.TEXT_NODE) out.append(t.getNodeValue());
                    // 한글은 줄바꿈과 빈칸을 글 안에 요소로 둔다.
                    else if (is(t, "lineBreak") || is(t, "tab") || is(t, "nbSpace") || is(t, "fwSpace")) out.append(' ');
                }
            } else if (is(e, "br") || is(e, "tab") && !is(e.getParentNode(), "tabs") || is(e, "cr")) {
                out.append(' ');
            } else {
                if (is(e, "p") && !out.isEmpty()) out.append('\n');
                read(e, out);
            }
        }
    }
}
