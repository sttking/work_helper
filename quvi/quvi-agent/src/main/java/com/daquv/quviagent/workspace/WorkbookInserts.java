package com.daquv.quviagent.workspace;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;

import org.apache.poi.openxml4j.exceptions.InvalidFormatException;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.opc.PackagePart;
import org.apache.poi.openxml4j.opc.PackageRelationship;
import org.apache.poi.openxml4j.opc.TargetMode;
import org.apache.poi.openxml4j.opc.internal.MemoryPackagePart;
import org.w3c.dom.Attr;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.SAXException;

import com.daquv.quviagent.workspace.SheetRefs.Area;
import com.daquv.quviagent.workspace.SheetRefs.Line;
import com.daquv.quviagent.workspace.fileextract.SafeXml;

/**
 * 통합문서에 행이나 열을 넣는다 — 밀린 자리를 가리키는 것을 모두 따라 옮긴다: 모든 시트의 수식, 이름, 병합, 조건부 서식, 유효성 검사,
 * 자동 필터, 표, 차트, 그림의 자리, 스파크라인, 메모, 피벗의 원본.
 *
 * <p>POI 의 {@code shiftRows}·{@code shiftColumns} 는 이 가운데 차트·유효성 검사·스파크라인·그림의 자리를 옮기지 않아, 파일이 열리지만 다른
 * 칸을 가리킨다. 그래서 POI 가 열기 전의 XML 에서 옮긴다.
 *
 * <p>넣는 자리 바로 앞에서 끝나는 범위는 새 줄까지 품는다 — 합계 줄 바로 앞에 넣은 달이 합계에서 빠지면 사람은 틀린 합계를 받는다. 엑셀은
 * 그렇게 하지 않으므로 무엇을 넓혔는지 돌려준다. 넣는 자리보다 앞에 선 수식(누계)은 넓히지 않는다. 앞줄을 이어 가던 수식(잔액)도 같은 까닭으로
 * 새 줄을 이어 가게 하고 돌려준다.
 */
final class WorkbookInserts {

    static final int MAX_LINES = 10_000;

    private static final Pattern AT = Pattern.compile("(?<column>[A-Z]{1,3})|(?<row>[1-9][0-9]{0,6})");
    private static final Set<String> FORMULAS = Set.of("f", "formula", "formula1", "formula2", "calculatedColumnFormula", "totalsRowFormula");
    private static final Set<String> AREAS = Set.of("dimension", "mergeCell", "hyperlink", "autoFilter", "sortState", "sortCondition");
    private static final Set<String> GROWING_LISTS = Set.of("conditionalFormatting", "dataValidation", "protectedRange", "ignoredError");
    private static final Pattern VML_LINE = Pattern.compile("<(x:Row|x:Column)>\\s*([0-9]+)\\s*</");
    private static final Pattern VML_ANCHOR = Pattern.compile("<x:Anchor>([^<]*)</x:Anchor>");
    private static final Pattern VML_FORMULA = Pattern.compile("<(x:Fmla(?:Link|Range|Txbx|Pict))>([^<]*)</");

    private final OPCPackage pkg;
    private final Map<PackagePart, Document> open = new LinkedHashMap<>();
    /** 시트 이름 → 시트. 통합문서의 순서대로. */
    private final Map<String, PackagePart> sheets = new LinkedHashMap<>();
    private final Document workbook;

    private final Listed filled = new Listed();
    private final Listed grown = new Listed();
    private final Listed leftOut = new Listed();
    private final Listed relinked = new Listed();
    private final Listed notRelinked = new Listed();
    private long cellsAdded;

    /** 보고에 싣는 수식들 — 앞의 몇 개와 모두 몇 개인지. 뒤이은 넣기가 자리를 또 옮기므로 다 끝난 뒤에 읽는다. */
    private static final class Listed {
        private final Map<Element, Supplier<String>> found = new LinkedHashMap<>();

        void add(Element formula, Supplier<String> at) {
            found.putIfAbsent(formula, at);
        }

        void into(Map<String, Object> report, String name) {
            if (found.isEmpty()) return;
            report.put(name, found.entrySet().stream().limit(WorkspaceTemplateFiller.MAX_LISTED)
                    .map(e -> e.getValue().get() + " = " + e.getKey().getTextContent()).toList());
            if (found.size() > WorkspaceTemplateFiller.MAX_LISTED) report.put(name + "Total", found.size());
        }
    }

    private record Step(String sheet, PackagePart part, boolean rows, int at, int count) {
        Area shift(Area area, boolean grow) {
            return SheetRefs.shift(area, rows, at, count, grow);
        }
    }

    /**
     * {@code pkg} 를 제자리에서 고친다.
     *
     * @param inserts 자리는 모두 고치기 전 파일의 것이다
     * @return agent 에게 돌려줄 것
     * @throws IllegalArgumentException 시트나 자리가 틀렸거나, 엑셀도 끼워 넣지 못하는 자리다
     */
    static Map<String, Object> apply(OPCPackage pkg, List<WriteFileArgs.Insert> inserts) throws IOException {
        try {
            return new WorkbookInserts(pkg).run(inserts);
        } catch (InvalidFormatException | SAXException | TransformerException e) {
            throw new IllegalArgumentException("The template cannot be read as an .xlsx workbook: " + e.getMessage(), e);
        }
    }

    private WorkbookInserts(OPCPackage pkg) throws IOException, InvalidFormatException, SAXException {
        this.pkg = pkg;
        PackagePart main = null;
        for (PackageRelationship r : pkg.getRelationships()) {
            if (r.getRelationshipType().endsWith("/officeDocument")) main = pkg.getPart(r);
        }
        if (main == null) throw new InvalidFormatException("no workbook part");
        workbook = read(main);
        for (Element sheet : all(workbook, "sheet")) {
            for (int i = 0; i < sheet.getAttributes().getLength(); i++) {
                Attr a = (Attr) sheet.getAttributes().item(i);
                if (!"id".equals(a.getLocalName()) || a.getNamespaceURI() == null) continue;
                PackageRelationship r = main.getRelationship(a.getValue());
                if (r != null && r.getRelationshipType().endsWith("/worksheet")) {
                    sheets.put(sheet.getAttribute("name"), main.getRelatedPart(r));
                }
            }
        }
        // 어느 칸부터 셈할지 적은 목록이다. 수식이 옮겨지면 맞지 않고, 없으면 엑셀이 다시 만든다.
        for (PackageRelationship r : main.getRelationships()) {
            if (r.getRelationshipType().endsWith("/calcChain")) {
                PackagePart chain = main.getRelatedPart(r);
                main.removeRelationship(r.getId());
                pkg.removePart(chain);
                break;
            }
        }
    }

    private Map<String, Object> run(List<WriteFileArgs.Insert> inserts)
            throws IOException, InvalidFormatException, SAXException, TransformerException {
        List<Step> steps = new ArrayList<>();
        for (int i = 0; i < inserts.size(); i++) steps.add(stepOf(inserts.get(i), "insert[" + i + "]"));
        for (PackagePart sheet : sheets.values()) prepare(read(sheet).getDocumentElement());
        // 뒤에서부터 넣으면 앞의 자리가 그대로다.
        List<Step> order = new ArrayList<>(steps);
        order.sort(Comparator.comparingInt((Step s) -> s.at).reversed());
        for (Step step : order) {
            refuseWhatExcelRefuses(step);
            insert(step);
        }
        save();
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("inserted", steps.stream().map(s -> s.count + (s.rows ? " rows" : " columns") + " before " + s.sheet + "!"
                + (s.rows ? String.valueOf(s.at) : columnName(s.at))).toList());
        filled.into(report, "formulasFilled");
        grown.into(report, "rangesGrown");
        leftOut.into(report, "rangesNotGrown");
        relinked.into(report, "formulasRelinked");
        notRelinked.into(report, "formulasNotRelinked");
        return report;
    }

    private Step stepOf(WriteFileArgs.Insert insert, String path) {
        Matcher at = insert == null || insert.at() == null ? null : AT.matcher(insert.at().trim().toUpperCase(Locale.ROOT));
        if (insert == null || insert.sheet() == null || at == null || !at.matches()) {
            throw new IllegalArgumentException(path + " needs sheet and at — a row number like \"7\" or a column letter like \"E\"");
        }
        String name = sheets.keySet().stream().filter(insert.sheet()::equalsIgnoreCase).findFirst().orElseThrow(() ->
                new IllegalArgumentException(path + ": no sheet '" + insert.sheet() + "' in the template — sheets are " + sheets.keySet()));
        boolean rows = at.group("row") != null;
        Area cell = SheetRefs.areaOf(rows ? "A" + at.group("row") : at.group("column") + "1");
        int count = insert.count() == null ? 1 : insert.count();
        if (cell == null) throw new IllegalArgumentException(path + ".at '" + insert.at() + "' is past the end of a sheet");
        if (count < 1 || count > MAX_LINES) {
            throw new IllegalArgumentException(path + ".count must be 1 to " + MAX_LINES);
        }
        return new Step(name, sheets.get(name), rows, cell.first(rows).at(), count);
    }

    // ===== 읽고 쓰기 =====

    private Document read(PackagePart part) throws IOException, SAXException {
        Document doc = open.get(part);
        if (doc == null) {
            try (InputStream in = part.getInputStream()) {
                doc = SafeXml.documentBuilderFactory().newDocumentBuilder().parse(in);
            } catch (javax.xml.parsers.ParserConfigurationException e) {
                throw new IllegalStateException("XML 파서 생성 실패", e);
            }
            open.put(part, doc);
        }
        return doc;
    }

    private void save() throws IOException, TransformerException {
        Transformer writer = TransformerFactory.newInstance().newTransformer();
        writer.setOutputProperty(OutputKeys.ENCODING, StandardCharsets.UTF_8.name());
        for (Map.Entry<PackagePart, Document> e : open.entrySet()) {
            e.getValue().setXmlStandalone(true);
            try (OutputStream out = replacing(e.getKey())) {
                writer.transform(new DOMSource(e.getValue()), new StreamResult(out));
            }
        }
    }

    // 한 번 고친 part 는 메모리에 있고, 거기에 다시 쓰면 앞의 내용 뒤에 붙는다.
    private static OutputStream replacing(PackagePart part) throws IOException {
        if (part instanceof MemoryPackagePart) part.clear();
        return part.getOutputStream();
    }

    /** {@code part} 에서 관계 {@code type} 으로 닿는 part 들. */
    private static List<PackagePart> related(PackagePart part, String type) throws InvalidFormatException {
        List<PackagePart> found = new ArrayList<>();
        for (PackageRelationship r : part.getRelationships()) {
            if (r.getTargetMode() == TargetMode.INTERNAL && r.getRelationshipType().endsWith("/" + type)) found.add(part.getRelatedPart(r));
        }
        return found;
    }

    // ===== 시트를 다루기 쉽게 =====

    /** 자리를 안 적은 행과 칸에 자리를 적고, 함께 쓰는 수식을 칸마다의 수식으로 푼다 — 끼어든 줄 앞뒤로 갈라지면 같은 수식이 아니다. */
    private static void prepare(Element sheet) {
        Map<String, Element> masters = new LinkedHashMap<>();
        int row = 0;
        for (Element r : rowsOf(sheet)) {
            row = r.hasAttribute("r") ? Integer.parseInt(r.getAttribute("r")) : row + 1;
            r.setAttribute("r", String.valueOf(row));
            r.removeAttribute("spans");
            int column = 0;
            for (Element c : children(r, "c")) {
                column = c.hasAttribute("r") ? SheetRefs.areaOf(c.getAttribute("r")).column1().at() : column + 1;
                c.setAttribute("r", columnName(column) + row);
                Element f = child(c, "f");
                if (f != null && "shared".equals(f.getAttribute("t")) && !f.getTextContent().isEmpty()) {
                    masters.put(f.getAttribute("si"), c);
                }
            }
        }
        Map<String, String> texts = new LinkedHashMap<>();
        masters.forEach((id, c) -> texts.put(id, child(c, "f").getTextContent()));
        for (Element r : rowsOf(sheet)) {
            for (Element c : children(r, "c")) {
                Element f = child(c, "f");
                if (f == null || !"shared".equals(f.getAttribute("t"))) continue;
                Element master = masters.get(f.getAttribute("si"));
                if (master != null && master != c) {
                    Area from = SheetRefs.areaOf(master.getAttribute("r"));
                    Area to = SheetRefs.areaOf(c.getAttribute("r"));
                    f.setTextContent(SheetRefs.translate(texts.get(f.getAttribute("si")),
                            to.row1().at() - from.row1().at(), to.column1().at() - from.column1().at()));
                }
                f.removeAttribute("t");
                f.removeAttribute("si");
                f.removeAttribute("ref");
            }
        }
    }

    private void refuseWhatExcelRefuses(Step step) throws InvalidFormatException, IOException, SAXException {
        String where = step.sheet + "!" + (step.rows ? String.valueOf(step.at) : columnName(step.at));
        Element sheet = read(step.part).getDocumentElement();
        int last = 0;
        long copied = 0;
        for (Element r : rowsOf(sheet)) {
            for (Element c : children(r, "c")) {
                Area at = SheetRefs.areaOf(c.getAttribute("r"));
                int line = at.first(step.rows).at();
                last = Math.max(last, line);
                if (line == Math.max(1, step.at - 1)) copied++;
                Element f = child(c, "f");
                if (f == null || !f.hasAttribute("ref")) continue;
                if (splits(SheetRefs.areaOf(f.getAttribute("ref")), step)) {
                    throw new IllegalArgumentException(where + " is inside the array formula over " + f.getAttribute("ref")
                            + " — Excel changes such a range only as a whole; insert outside it");
                }
            }
        }
        if (last >= step.at && last + step.count > (step.rows ? SheetRefs.MAX_ROW : SheetRefs.MAX_COLUMN)) {
            throw new IllegalArgumentException("Inserting " + step.count + " at " + where + " pushes cells past the end of the sheet");
        }
        // 칸이 없는 줄도 줄마다 요소 하나를 만든다.
        cellsAdded += step.count * Math.max(1, copied);
        if (cellsAdded > WorkspaceTemplatePlacements.MAX_CELLS) {
            throw new IllegalArgumentException("Inserting " + step.count + " at " + where + " brings the new cells of this call to "
                    + cellsAdded + " (at most " + WorkspaceTemplatePlacements.MAX_CELLS
                    + ") — insert fewer, or over several calls with the written file as the next template");
        }
        for (PackagePart pivot : related(step.part, "pivotTable")) {
            for (Element location : all(read(pivot), "location")) {
                if (splits(SheetRefs.areaOf(location.getAttribute("ref")), step)) {
                    throw new IllegalArgumentException(where + " is inside the pivot table at " + location.getAttribute("ref")
                            + " — Excel does not insert there; insert outside it, or into the pivot's source data");
                }
            }
        }
        for (PackagePart table : related(step.part, "table")) {
            Element t = read(table).getDocumentElement();
            if (!step.rows && "queryTable".equals(t.getAttribute("tableType")) && splits(SheetRefs.areaOf(t.getAttribute("ref")), step)) {
                throw new IllegalArgumentException(where + " is inside a table filled by an outside query — its columns come from the query");
            }
        }
    }

    private static boolean splits(Area area, Step step) {
        return area != null && area.first(step.rows).at() < step.at && area.last(step.rows).at() >= step.at;
    }

    // ===== 넣기 =====

    private void insert(Step step) throws IOException, InvalidFormatException, SAXException {
        Element sheet = read(step.part).getDocumentElement();
        Runs runs = filledRuns(sheet, step);
        for (Map.Entry<String, PackagePart> e : sheets.entrySet()) {
            moveFormulasOf(read(e.getValue()).getDocumentElement(), e.getKey(), step);
        }
        moveSheet(sheet, step);
        relink(sheet, step, runs);
        addCells(sheet, step, runs.last);
        moveNames(step);
        for (PackagePart table : related(step.part, "table")) moveTable(read(table).getDocumentElement(), sheet, step);
        for (PackagePart pivot : related(step.part, "pivotTable")) {
            for (Element location : all(read(pivot), "location")) moveArea(location, "ref", step, false);
        }
        for (PackagePart comments : related(step.part, "comments")) moveComments(read(comments), step);
        for (PackagePart comments : related(step.part, "threadedComment")) moveComments(read(comments), step);
        for (PackagePart drawing : related(step.part, "drawing")) moveAnchors(read(drawing), step);
        for (PackagePart vml : related(step.part, "vmlDrawing")) moveVml(vml, step);
        for (PackagePart part : pkg.getParts()) {
            String type = part.getContentType();
            if (type.endsWith("drawingml.chart+xml") || type.endsWith("chartex+xml")) {
                for (Element f : all(read(part), "f")) moveText(f, null, step, true, null);
            } else if (type.endsWith("drawing+xml")) {
                for (Element shape : all(read(part), "sp")) moveAttribute(shape, "textlink", step);
            } else if (type.endsWith("controlproperties+xml")) {
                Element control = read(part).getDocumentElement();
                moveAttribute(control, "fmlaLink", step);
                moveAttribute(control, "fmlaRange", step);
            } else if (type.endsWith("pivotCacheDefinition+xml")) {
                for (Element source : all(read(part), "worksheetSource")) {
                    if (step.sheet.equalsIgnoreCase(source.getAttribute("sheet"))) moveArea(source, "ref", step, true);
                }
            }
        }
    }

    /**
     * @param last 바로 앞 줄의 칸 가운데 새 줄에도 이어 적을 것
     * @param next 넣는 자리의 칸 가운데 {@code last} 의 수식을 그대로 이어받던 것
     */
    private record Runs(Set<Element> last, Set<Element> next) {}

    /** 앞 줄의 칸 가운데, 옆 칸과 같은 수식이 이어지는 것 — 새 줄에도 이어 적는다. 한 번만 선 수식(합계)은 잇지 않는다. */
    private static Runs filledRuns(Element sheet, Step step) {
        Map<Integer, Map<Integer, Element>> near = new TreeMap<>();
        for (Element r : rowsOf(sheet)) {
            for (Element c : children(r, "c")) {
                Area at = SheetRefs.areaOf(c.getAttribute("r"));
                int line = at.first(step.rows).at();
                if (line >= step.at - 2 && line <= step.at && plainFormula(c) != null) {
                    near.computeIfAbsent(line, k -> new TreeMap<>()).put(at.first(!step.rows).at(), c);
                }
            }
        }
        Runs runs = new Runs(new HashSet<>(), new HashSet<>());
        near.getOrDefault(step.at - 1, Map.of()).forEach((across, c) -> {
            for (int by : new int[] {-1, 1}) {
                Element beside = near.getOrDefault(step.at - 1 + by, Map.of()).get(across);
                if (beside != null && plainFormula(beside).equals(SheetRefs.translate(plainFormula(c), step.rows ? by : 0, step.rows ? 0 : by))) {
                    runs.last.add(c);
                    if (by == 1) runs.next.add(beside);
                }
            }
        });
        return runs;
    }

    /**
     * 앞줄을 이어 가던 수식(잔액 {@code =B3+A4})이 새 줄의 마지막 것을 이어 가게 한다 — 그대로 두면 새 줄의 금액이 그 뒤 모두에서 빠진다.
     * 같은 수식이 이어지던 것만 고치고, 새 줄에 수식이 이어졌는데도 앞줄을 읽는 나머지는 알리기만 한다.
     */
    private void relink(Element sheet, Step step, Runs runs) {
        Set<Integer> continued = new HashSet<>();
        for (Element c : runs.last) continued.add(SheetRefs.areaOf(c.getAttribute("r")).first(!step.rows).at());
        for (Element r : rowsOf(sheet)) {
            for (Element c : children(r, "c")) {
                Area at = SheetRefs.areaOf(c.getAttribute("r"));
                int line = at.first(step.rows).at();
                String before = plainFormula(c);
                if (line < step.at + step.count || before == null) continue;
                boolean next = runs.next.contains(c);
                int across = at.first(!step.rows).at();
                boolean[] stays = {false};
                String after = SheetRefs.rewrite(before, (named, area) -> {
                    Line read = area.first(step.rows);
                    if (!area.single() || read.at() != step.at - 1 || !isHere(named, step.sheet, step)) return area;
                    if (next) {
                        Line to = new Line(step.at + step.count - 1, false);
                        return read.fixed() ? area : area.with(step.rows, to, to);
                    }
                    int from = area.first(!step.rows).at();
                    stays[0] |= continued.contains(from) || line == step.at + step.count && from == across;
                    return area;
                });
                Element f = child(c, "f");
                Supplier<String> where = () -> step.sheet + "!" + c.getAttribute("r");
                if (!after.equals(before)) {
                    f.setTextContent(after);
                    relinked.add(f, where);
                } else if (stays[0]) {
                    notRelinked.add(f, where);
                }
            }
        }
    }

    private static String plainFormula(Element cell) {
        Element f = child(cell, "f");
        return f == null || f.hasAttribute("ref") || f.getTextContent().isEmpty() ? null : f.getTextContent();
    }

    /** 시트 하나에 있는 모든 수식 — 칸, 조건부 서식, 유효성 검사, 스파크라인. */
    private void moveFormulasOf(Element sheet, String name, Step step) {
        boolean here = name.equals(step.sheet);
        for (Element r : rowsOf(sheet)) {
            for (Element c : children(r, "c")) {
                Element f = child(c, "f");
                if (f == null) continue;
                Area at = SheetRefs.areaOf(c.getAttribute("r"));
                int line = at.first(step.rows).at();
                boolean grow = !here || line >= step.at;
                // 바로 앞 줄의 수식은 제 줄까지의 누계다 — 빠졌다고 알릴 것이 아니다.
                Supplier<String> where = () -> name + "!" + c.getAttribute("r");
                moveText(f, name, step, grow, where);
                if (!grow && line < step.at - 1) noteLeftOut(f, name, step, where);
                for (String attribute : List.of("ref", "r1", "r2")) if (here) moveArea(f, attribute, step, false);
            }
        }
        for (Element e : outsideCells(sheet)) {
            if (!FORMULAS.contains(e.getLocalName()) || !children(e, null).isEmpty()) continue;
            Element place = sibling(e, "sqref");
            Area first = place == null ? null : SheetRefs.areaOf(place.getTextContent().trim().split("\\s+")[0]);
            // 규칙의 수식은 첫 칸을 기준으로 칸마다 밀려 읽힌다 — 끝을 넓히는 것은 두 끝이 못 박힌 범위뿐이다.
            boolean rule = !"sparkline".equals(e.getParentNode().getLocalName());
            boolean grow = !here || rule || first != null && first.first(step.rows).at() >= step.at;
            e.setTextContent(moved(e.getTextContent(), name, step, a -> grow && (!rule || a.first(step.rows).fixed() && a.last(step.rows).fixed())));
        }
        for (Element link : outsideCells(sheet)) {
            if ("hyperlink".equals(link.getLocalName())) moveAttribute(link, "location", step);
        }
    }

    private void noteLeftOut(Element f, String sheet, Step step, Supplier<String> at) {
        boolean[] found = {false};
        SheetRefs.rewrite(f.getTextContent(), (named, area) -> {
            found[0] |= isHere(named, sheet, step) && SheetRefs.endsBefore(area, step.rows, step.at);
            return area;
        });
        if (found[0]) leftOut.add(f, at);
    }

    private static boolean isHere(String named, String context, Step step) {
        return named == null ? step.sheet.equals(context) : named.equalsIgnoreCase(step.sheet);
    }

    private static String moved(String formula, String context, Step step, Predicate<Area> grow) {
        return SheetRefs.rewrite(formula, (named, area) -> isHere(named, context, step) ? step.shift(area, grow.test(area)) : area);
    }

    /** @param at 넓혔을 때 알릴 자리, 알리지 않을 것이면 null */
    private void moveText(Element f, String context, Step step, boolean grow, Supplier<String> at) {
        String before = f.getTextContent();
        boolean[] grew = {false};
        String after = moved(before, context, step, a -> {
            grew[0] |= grow && SheetRefs.endsBefore(a, step.rows, step.at);
            return grow;
        });
        if (after.equals(before)) return;
        f.setTextContent(after);
        if (grew[0] && at != null) grown.add(f, at);
    }

    private static void moveAttribute(Element e, String name, Step step) {
        if (e.hasAttribute(name)) e.setAttribute(name, moved(e.getAttribute(name), null, step, a -> false));
    }

    private static void moveArea(Element e, String attribute, Step step, boolean grow) {
        if (!e.hasAttribute(attribute)) return;
        StringBuilder out = new StringBuilder();
        for (String ref : e.getAttribute(attribute).trim().split("\\s+")) out.append(out.isEmpty() ? "" : " ").append(movedRef(ref, step, grow));
        e.setAttribute(attribute, out.toString());
    }

    private static String movedRef(String ref, Step step, boolean grow) {
        Area area = SheetRefs.areaOf(ref);
        return area == null ? ref : step.shift(area, grow).text();
    }

    private void moveSheet(Element sheet, Step step) {
        for (Element r : rowsOf(sheet)) {
            int row = Integer.parseInt(r.getAttribute("r"));
            if (step.rows && row < step.at) continue;
            if (step.rows) r.setAttribute("r", String.valueOf(row + step.count));
            for (Element c : children(r, "c")) moveArea(c, "r", step, false);
        }
        for (Element e : outsideCells(sheet)) {
            String name = e.getLocalName();
            if (AREAS.contains(name)) {
                Area before = SheetRefs.areaOf(e.getAttribute("ref"));
                moveArea(e, "ref", step, "autoFilter".equals(name));
                if ("autoFilter".equals(name) && before != null) moveFilterColumns(e, before, step);
            } else if (GROWING_LISTS.contains(name)) {
                moveArea(e, "sqref", step, true);
            } else if ("sqref".equals(name)) {
                boolean spark = "sparkline".equals(e.getParentNode().getLocalName());
                StringBuilder out = new StringBuilder();
                for (String ref : e.getTextContent().trim().split("\\s+")) out.append(out.isEmpty() ? "" : " ").append(movedRef(ref, step, !spark));
                e.setTextContent(out.toString());
            } else if ("selection".equals(name)) {
                moveArea(e, "activeCell", step, false);
                moveArea(e, "sqref", step, false);
            } else if ("pane".equals(name) || "sheetView".equals(name)) {
                moveView(e, step);
            } else if ("inputCells".equals(name) || "cellWatch".equals(name)) {
                moveArea(e, "r", step, false);
            } else if ("brk".equals(name) && e.getParentNode().getLocalName().equals(step.rows ? "rowBreaks" : "colBreaks")) {
                int id = Integer.parseInt(e.getAttribute("id"));
                if (id >= step.at) e.setAttribute("id", String.valueOf(id + step.count));
            }
        }
        if (!step.rows) moveColumns(sheet, step);
    }

    /** 틀 고정 안쪽에 넣으면 고정한 줄이 는다. 첫머리가 넣는 자리이면 그대로 두어 새 줄이 보인다. */
    private static void moveView(Element view, Step step) {
        String split = step.rows ? "ySplit" : "xSplit";
        if (view.getAttribute("state").startsWith("frozen") && view.hasAttribute(split)) {
            int lines = (int) Double.parseDouble(view.getAttribute(split));
            if (step.at <= lines) view.setAttribute(split, String.valueOf(lines + step.count));
        }
        Area top = SheetRefs.areaOf(view.getAttribute("topLeftCell"));
        if (top != null && top.first(step.rows).at() > step.at) moveArea(view, "topLeftCell", step, false);
    }

    private static void moveFilterColumns(Element filter, Area before, Step step) {
        if (step.rows || !splits(before, step)) return;
        for (Element column : children(filter, "filterColumn")) {
            int id = Integer.parseInt(column.getAttribute("colId"));
            if (before.column1().at() + id >= step.at) column.setAttribute("colId", String.valueOf(id + step.count));
        }
    }

    /** 열의 너비와 서식 — 새 열은 바로 앞 열의 것을 따른다. */
    private static void moveColumns(Element sheet, Step step) {
        Element cols = child(sheet, "cols");
        if (cols == null) return;
        Element like = null;
        Element next = null;
        for (Element col : children(cols, "col")) {
            int min = Integer.parseInt(col.getAttribute("min"));
            int max = Integer.parseInt(col.getAttribute("max"));
            int before = Math.max(1, step.at - 1);
            if (min <= before && max >= before) like = (Element) col.cloneNode(true);
            if (max < step.at) continue;
            if (min < step.at) {
                Element head = (Element) col.cloneNode(true);
                head.setAttribute("max", String.valueOf(step.at - 1));
                cols.insertBefore(head, col);
                min = step.at;
            }
            if (next == null) next = col;
            if (min + step.count > SheetRefs.MAX_COLUMN) {
                if (next == col) next = null;
                cols.removeChild(col);
                continue;
            }
            col.setAttribute("min", String.valueOf(min + step.count));
            col.setAttribute("max", String.valueOf(Math.min(max + step.count, SheetRefs.MAX_COLUMN)));
        }
        if (like != null) {
            like.setAttribute("min", String.valueOf(step.at));
            like.setAttribute("max", String.valueOf(step.at + step.count - 1));
            like.removeAttribute("hidden");
            like.removeAttribute("collapsed");
            cols.insertBefore(like, next);
        }
    }

    /** 새 줄의 칸 — 서식은 바로 앞 줄(맨 앞이면 뒤 줄)의 것이고, 값은 없다. 이어지던 수식만 이어 적는다. */
    private void addCells(Element sheet, Step step, Set<Element> toFill) {
        int like = step.at > 1 ? step.at - 1 : step.at + step.count;
        if (!step.rows) {
            for (Element r : rowsOf(sheet)) {
                List<Element> cells = children(r, "c");
                Element model = cells.stream().filter(c -> SheetRefs.areaOf(c.getAttribute("r")).column1().at() == like).findFirst().orElse(null);
                if (model == null) continue;
                Node before = cells.stream().filter(c -> SheetRefs.areaOf(c.getAttribute("r")).column1().at() >= step.at + step.count)
                        .findFirst().orElse(null);
                for (int k = 0; k < step.count; k++) {
                    r.insertBefore(cellLike(model, columnName(step.at + k) + r.getAttribute("r"), 0, k + 1, step, toFill), before);
                }
            }
            return;
        }
        Element data = child(sheet, "sheetData");
        Element model = null;
        Node before = null;
        for (Element r : rowsOf(sheet)) {
            int row = Integer.parseInt(r.getAttribute("r"));
            if (row == like) model = r;
            if (row >= step.at + step.count && before == null) before = r;
        }
        if (model == null) return;
        for (int k = 0; k < step.count; k++) {
            Element row = (Element) model.cloneNode(false);
            row.setAttribute("r", String.valueOf(step.at + k));
            row.removeAttribute("hidden");
            row.removeAttribute("collapsed");
            for (Element c : children(model, "c")) {
                row.appendChild(cellLike(c, columnName(SheetRefs.areaOf(c.getAttribute("r")).column1().at()) + (step.at + k), k + 1, 0, step, toFill));
            }
            data.insertBefore(row, before);
        }
    }

    private Element cellLike(Element model, String at, int rows, int columns, Step step, Set<Element> toFill) {
        Element cell = (Element) model.cloneNode(false);
        for (String attribute : List.of("t", "cm", "vm")) cell.removeAttribute(attribute);
        cell.setAttribute("r", at);
        if (toFill.contains(model)) {
            Element f = (Element) child(model, "f").cloneNode(false);
            String text = SheetRefs.translate(child(model, "f").getTextContent(), rows, columns);
            f.setTextContent(text);
            cell.appendChild(f);
            filled.add(f, () -> step.sheet + "!" + cell.getAttribute("r"));
        }
        return cell;
    }

    private void moveNames(Step step) {
        for (Element name : all(workbook, "definedName")) {
            String called = name.getAttribute("name");
            // 쪽마다 되풀이할 제목 줄은 새 줄을 품지 않는다.
            moveText(name, null, step, !"_xlnm.Print_Titles".equals(called), called.startsWith("_xlnm.") ? null : () -> called);
        }
    }

    private static void moveTable(Element table, Element sheet, Step step) {
        Area before = SheetRefs.areaOf(table.getAttribute("ref"));
        // 표의 끝에 이어 넣은 행은 표의 행이다. 요약 행이 있으면 그 앞에 넣는 것이 이미 표의 안이다.
        boolean grow = step.rows && !(table.hasAttribute("totalsRowCount") && !"0".equals(table.getAttribute("totalsRowCount")));
        moveArea(table, "ref", step, grow);
        // 필터와 정렬은 요약 행을 뺀 자리다.
        for (Element filter : all(table, "autoFilter")) {
            Area filtered = SheetRefs.areaOf(filter.getAttribute("ref"));
            moveArea(filter, "ref", step, step.rows);
            if (filtered != null) moveFilterColumns(filter, filtered, step);
        }
        for (String sorted : List.of("sortState", "sortCondition")) for (Element e : all(table, sorted)) moveArea(e, "ref", step, step.rows);
        for (Element f : all(table, "calculatedColumnFormula")) f.setTextContent(moved(f.getTextContent(), step.sheet, step, a -> false));
        for (Element f : all(table, "totalsRowFormula")) f.setTextContent(moved(f.getTextContent(), step.sheet, step, a -> true));
        if (!step.rows && before != null && splits(before, step)) addTableColumns(table, sheet, before, step);
    }

    /** 표의 열은 저마다 이름이 있고 머리글 칸의 글과 같아야 한다 — 다르면 엑셀이 파일을 고쳐 연다. */
    private static void addTableColumns(Element table, Element sheet, Area before, Step step) {
        Element columns = child(table, "tableColumns");
        List<Element> was = children(columns, "tableColumn");
        Set<String> names = new HashSet<>();
        int id = 0;
        for (Element c : was) {
            names.add(c.getAttribute("name").toLowerCase(Locale.ROOT));
            id = Math.max(id, Integer.parseInt(c.getAttribute("id")));
        }
        Node next = was.get(step.at - before.column1().at());
        boolean header = !"0".equals(table.getAttribute("headerRowCount"));
        int n = 0;
        for (int k = 0; k < step.count; k++) {
            String name;
            do name = "Column" + ++n; while (!names.add(name.toLowerCase(Locale.ROOT)));
            Element column = table.getOwnerDocument().createElementNS(table.getNamespaceURI(),
                    table.getPrefix() == null ? "tableColumn" : table.getPrefix() + ":tableColumn");
            column.setAttribute("id", String.valueOf(++id));
            column.setAttribute("name", name);
            columns.insertBefore(column, next);
            if (header) writeText(sheet, before.row1().at(), step.at + k, name);
        }
        columns.setAttribute("count", String.valueOf(was.size() + step.count));
    }

    private static void writeText(Element sheet, int row, int column, String text) {
        String at = columnName(column) + row;
        for (Element r : rowsOf(sheet)) {
            if (Integer.parseInt(r.getAttribute("r")) != row) continue;
            for (Element c : children(r, "c")) {
                if (!at.equals(c.getAttribute("r"))) continue;
                while (c.hasChildNodes()) c.removeChild(c.getFirstChild());
                c.setAttribute("t", "inlineStr");
                String prefix = c.getPrefix() == null ? "" : c.getPrefix() + ":";
                Element is = c.getOwnerDocument().createElementNS(c.getNamespaceURI(), prefix + "is");
                Element t = c.getOwnerDocument().createElementNS(c.getNamespaceURI(), prefix + "t");
                t.setTextContent(text);
                is.appendChild(t);
                c.appendChild(is);
            }
        }
    }

    private static void moveComments(Document comments, Step step) {
        for (String name : List.of("comment", "threadedComment")) for (Element c : all(comments, name)) moveArea(c, "ref", step, false);
    }

    /** 그림과 차트의 자리 — 앵커의 행·열은 0부터다. */
    private static void moveAnchors(Document drawing, Step step) {
        for (Element anchor : children(drawing.getDocumentElement(), null)) {
            Element from = child(anchor, "from");
            Element to = child(anchor, "to");
            if (from == null) continue;
            boolean moves = lineOf(from, step) + 1 >= step.at;
            // 칸을 따라 커지지 않는 그림은 통째로 옮기거나 그대로 둔다.
            boolean ends = "oneCell".equals(anchor.getAttribute("editAs")) ? moves : to != null && lineOf(to, step) + 1 >= step.at;
            if (moves) moveCorner(from, step);
            if (to != null && ends) moveCorner(to, step);
        }
    }

    private static int lineOf(Element corner, Step step) {
        return Integer.parseInt(child(corner, step.rows ? "row" : "col").getTextContent().trim());
    }

    private static void moveCorner(Element corner, Step step) {
        child(corner, step.rows ? "row" : "col").setTextContent(String.valueOf(lineOf(corner, step) + step.count));
    }

    /** 메모 상자와 옛 양식 컨트롤 — XML 이 아닌 것도 있어 글로 고친다. */
    private static void moveVml(PackagePart part, Step step) throws IOException {
        String before;
        try (InputStream in = part.getInputStream()) {
            before = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        String after = VML_LINE.matcher(before).replaceAll(m -> {
            int line = Integer.parseInt(m.group(2));
            boolean mine = m.group(1).equals(step.rows ? "x:Row" : "x:Column");
            return "<" + m.group(1) + ">" + (mine && line + 1 >= step.at ? line + step.count : line) + "</";
        });
        after = VML_ANCHOR.matcher(after).replaceAll(m -> {
            String[] n = m.group(1).split(",");
            if (n.length != 8) return Matcher.quoteReplacement(m.group());
            for (int i : step.rows ? new int[] {2, 6} : new int[] {0, 4}) {
                int line = Integer.parseInt(n[i].trim());
                if (line + 1 >= step.at) n[i] = " " + (line + step.count);
            }
            return "<x:Anchor>" + String.join(",", n) + "</x:Anchor>";
        });
        after = VML_FORMULA.matcher(after).replaceAll(m ->
                Matcher.quoteReplacement("<" + m.group(1) + ">" + moved(m.group(2), step.sheet, step, a -> false) + "</"));
        if (after.equals(before)) return;
        try (OutputStream out = replacing(part)) {
            out.write(after.getBytes(StandardCharsets.UTF_8));
        }
    }

    // ===== DOM =====

    private static String columnName(int column) {
        return org.apache.poi.ss.util.CellReference.convertNumToColString(column - 1);
    }

    private static List<Element> rowsOf(Element sheet) {
        Element data = child(sheet, "sheetData");
        return data == null ? List.of() : children(data, "row");
    }

    /** @param name null 이면 모두 */
    private static List<Element> children(Element parent, String name) {
        List<Element> found = new ArrayList<>();
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && (name == null || name.equals(e.getLocalName()))) found.add(e);
        }
        return found;
    }

    private static Element child(Element parent, String name) {
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && name.equals(e.getLocalName())) return e;
        }
        return null;
    }

    private static Element sibling(Element e, String name) {
        return child((Element) e.getParentNode(), name);
    }

    private static List<Element> all(Document doc, String name) {
        return all(doc.getDocumentElement(), name);
    }

    private static List<Element> all(Element root, String name) {
        List<Element> found = new ArrayList<>();
        collect(root, found, false);
        found.removeIf(e -> !Objects.equals(name, e.getLocalName()));
        return found;
    }

    /** 시트의 칸들 밖에 있는 모든 요소. */
    private static List<Element> outsideCells(Element sheet) {
        List<Element> found = new ArrayList<>();
        collect(sheet, found, true);
        return found;
    }

    private static void collect(Element from, List<Element> into, boolean skipCells) {
        for (Element e : children(from, null)) {
            if (skipCells && "sheetData".equals(e.getLocalName())) continue;
            into.add(e);
            collect(e, into, skipCells);
        }
    }
}
