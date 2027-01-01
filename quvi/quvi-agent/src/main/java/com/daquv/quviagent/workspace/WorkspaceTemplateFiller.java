package com.daquv.quviagent.workspace;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.IntFunction;

import org.apache.poi.openxml4j.exceptions.InvalidFormatException;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.ss.formula.FormulaParseException;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.util.Units;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFGroupShape;
import org.apache.poi.xslf.usermodel.XSLFShape;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTable;
import org.apache.poi.xslf.usermodel.XSLFTableCell;
import org.apache.poi.xslf.usermodel.XSLFTableRow;
import org.apache.poi.xslf.usermodel.XSLFTextParagraph;
import org.apache.poi.xslf.usermodel.XSLFTextRun;
import org.apache.poi.xslf.usermodel.XSLFTextShape;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFTable;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFFooter;
import org.apache.poi.xwpf.usermodel.XWPFHeader;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTCell;
import org.w3c.dom.Element;

import com.daquv.quviagent.workspace.fileextract.ZipBombGuard;

/**
 * 올린 양식(xlsx·docx·pptx·hwpx·pdf)을 복사해 값만 채운다 — 서식·수식·차트·병합 셀은 POI 가 읽어 그대로 다시 쓴다. 원본은 건드리지 않는다.
 *
 * <p>docx·pptx 의 글 바꾸기는 문단의 run 을 이어 붙인 글에서 찾고, 바꾼 글은 찾은 글이 시작하는 run 에 넣고 나머지 글은 제 run 에
 * 남겨 run 의 서식을 지킨다(run 둘 이상에 걸친 글을 바꾸면 바꾼 글만 시작 run 의 서식을 따른다). 못 찾은 글은 조용히 넘기지 않고 보고에 싣는다.
 */
public final class WorkspaceTemplateFiller {

    /** @param report agent 에게 돌려줄 것 — 몇 칸·몇 곳을 바꿨는지와 못 찾은 것 */
    public record Result(byte[] bytes, Map<String, Object> report) {}

    static final int MAX_LISTED = 20;

    private WorkspaceTemplateFiller() {}

    public static Result fillWorkbook(byte[] template, List<WriteFileArgs.Cell> cells) throws IOException {
        return fillWorkbook(template, null, cells, null, null);
    }

    /**
     * 행·열을 먼저 넣고({@code insert}), placements 를 놓고, cells 를 그 위에 쓴다 — 머리글처럼 agent 가 직접 쓴 칸이 이긴다. placements 와
     * cells 의 자리는 넣은 뒤의 것이다.
     *
     * @param source placements 가 있을 때만 쓴다
     */
    public static Result fillWorkbook(byte[] template, List<WriteFileArgs.Insert> insert, List<WriteFileArgs.Cell> cells,
                                      List<WriteFileArgs.Placement> placements, WorkspaceResultTable.Source source)
            throws IOException {
        boolean hasCells = cells != null && !cells.isEmpty();
        boolean hasPlacements = placements != null && !placements.isEmpty();
        boolean hasInserts = insert != null && !insert.isEmpty();
        if (!hasCells && !hasPlacements && !hasInserts) {
            throw new IllegalArgumentException("An .xlsx template needs insert, cells — [{sheet, ref, value}] — or placements.");
        }
        ZipBombGuard.apply();
        OPCPackage pkg = open(template);
        Map<String, Object> inserted = hasInserts ? WorkbookInserts.apply(pkg, insert) : Map.of();
        try (XSSFWorkbook wb = new XSSFWorkbook(pkg)) {
            List<String> overwroteFormulas = new ArrayList<>();
            Consumer<String> formulas = at -> {
                if (overwroteFormulas.size() < MAX_LISTED) overwroteFormulas.add(at);
            };
            List<Map<String, Object>> placed = hasPlacements
                    ? WorkspaceTemplatePlacements.apply(wb, placements, source, formulas) : List.of();
            int cellsSet = hasCells ? cells.size() : 0;
            for (int i = 0; i < cellsSet; i++) {
                WriteFileArgs.Cell edit = cells.get(i);
                if (edit == null || edit.sheet() == null || edit.ref() == null) {
                    throw new IllegalArgumentException("cells[" + i + "] needs sheet and ref");
                }
                Sheet sheet = sheetOf(wb, edit.sheet(), "cells[" + i + "]");
                CellReference ref = refOf(edit.ref(), "cells[" + i + "].ref");
                Row row = sheet.getRow(ref.getRow());
                if (row == null) row = sheet.createRow(ref.getRow());
                Cell cell = row.getCell(ref.getCol());
                if (cell == null) cell = row.createCell(ref.getCol());
                if (cell.getCellType() == CellType.FORMULA && edit.formula() == null) {
                    formulas.accept(edit.sheet() + "!" + edit.ref());
                }
                if (edit.formula() == null) setValue(cell, edit.value());
                else setFormula(cell, edit.formula(), "cells[" + i + "].formula");
                renameTableColumn((XSSFSheet) sheet, cell);
            }
            int formulasLeft = dropCalculatedValues(wb);
            wb.setForceFormulaRecalculation(true);
            ByteArrayOutputStream out = new ByteArrayOutputStream(1 << 15);
            wb.write(out);
            Map<String, Object> report = new LinkedHashMap<>();
            report.putAll(inserted);
            report.put("cellsSet", cellsSet);
            if (hasPlacements) {
                report.put("placements", placed);
                if (placed.stream().anyMatch(p -> p.containsKey("truncated"))) {
                    report.put("note", "A placement marked truncated read only the first rows of its result — "
                            + "tell the user the form is incomplete.");
                }
            }
            if (formulasLeft > 0) {
                report.put("formulas", formulasLeft + " formula cells are worked out again when the file is opened. Until then "
                        + "they hold no result, so the file's extracted text shows them empty — do not read totals from it.");
            }
            if (!overwroteFormulas.isEmpty()) {
                report.put("overwroteFormulas", overwroteFormulas);
            }
            return new Result(out.toByteArray(), report);
        }
    }

    // 저장된 계산 값은 칸을 바꾸기 전의 것이다 — 남기면 다시 계산하지 않고 읽는 쪽(미리 보기, 추출한 글)이 낡은 합계를 맞는 값으로 보인다.
    private static int dropCalculatedValues(XSSFWorkbook wb) {
        int dropped = 0;
        for (Sheet sheet : wb) {
            for (Row row : sheet) {
                for (Cell cell : row) {
                    if (cell.getCellType() != CellType.FORMULA) continue;
                    CTCell stored = ((XSSFCell) cell).getCTCell();
                    if (stored.isSetV()) stored.unsetV();
                    if (stored.isSetT()) stored.unsetT();
                    dropped++;
                }
            }
        }
        return dropped;
    }

    static Sheet sheetOf(XSSFWorkbook wb, String name, String path) {
        Sheet sheet = wb.getSheet(name);
        if (sheet == null) {
            List<String> names = new ArrayList<>();
            wb.forEach(s -> names.add(s.getSheetName()));
            throw new IllegalArgumentException(path + ": no sheet '" + name + "' — sheets are " + names);
        }
        return sheet;
    }

    static CellReference refOf(String ref, String path) {
        try {
            return new CellReference(ref);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(path + " '" + ref + "' is not an A1 address");
        }
    }

    // 표의 열 이름은 머리글 칸의 글과 같아야 한다 — 다르면 엑셀이 파일이 손상됐다고 하고 고쳐 연다.
    private static void renameTableColumn(XSSFSheet sheet, Cell cell) {
        for (XSSFTable table : sheet.getTables()) {
            int column = cell.getColumnIndex() - table.getStartColIndex();
            if (table.getHeaderRowCount() > 0 && table.getStartRowIndex() == cell.getRowIndex()
                    && column >= 0 && cell.getColumnIndex() <= table.getEndColIndex() && cell.getCellType() == CellType.STRING) {
                table.getCTTable().getTableColumns().getTableColumnArray(column).setName(cell.getStringCellValue().replace("\n", "_x000a_"));
            }
        }
    }

    private static OPCPackage open(byte[] template) throws IOException {
        try {
            return OPCPackage.open(new ByteArrayInputStream(template));
        } catch (InvalidFormatException e) {
            throw new IllegalArgumentException("The template cannot be read as an .xlsx workbook: " + e.getMessage(), e);
        }
    }

    private static void setFormula(Cell cell, String formula, String path) {
        String text = formula.strip();
        if (text.startsWith("=")) text = text.substring(1);
        setValue(cell, null);
        try {
            cell.setCellFormula(text);
        } catch (FormulaParseException e) {
            throw new IllegalArgumentException(path + " '" + formula + "' is not a formula: " + e.getMessage());
        }
    }

    static void setValue(Cell cell, Object value) {
        // POI 는 수식 칸에 쓴 값을 그 수식의 결과로만 둔다 — 수식을 남기면 파일을 열 때 다시 계산돼 쓴 값이 사라진다.
        if (cell.getCellType() == CellType.FORMULA) {
            if (cell.isPartOfArrayFormulaGroup() && cell.getArrayFormulaRange().getNumberOfCells() > 1) {
                throw new IllegalArgumentException(cell.getSheet().getSheetName() + "!" + cell.getAddress()
                        + " is part of an array formula over " + cell.getArrayFormulaRange().formatAsString()
                        + " — Excel changes such a range only as a whole; leave these cells out");
            }
            cell.removeFormula();
        }
        CTCell stored = ((XSSFCell) cell).getCTCell();
        if (stored.isSetIs()) stored.unsetIs();
        if (value == null) {
            cell.setBlank();
        } else if (value instanceof Number n) {
            cell.setCellValue(n.doubleValue());
        } else if (value instanceof Boolean b) {
            cell.setCellValue(b);
        } else {
            cell.setCellValue(String.valueOf(value));
        }
    }

    public static Result fillDocx(byte[] template, List<WriteFileArgs.Replacement> replacements) throws IOException {
        return fillDocx(template, replacements, null);
    }

    /** 표의 자리는 원본에서 찾고, 글을 바꾼 뒤 표를 고친다 — 새로 적은 글은 바꾸기가 건드리지 않는다. */
    public static Result fillDocx(byte[] template, List<WriteFileArgs.Replacement> replacements,
                                  List<WriteFileArgs.TableEdit> tableEdits) throws IOException {
        List<WriteFileArgs.Replacement> reps = checked(replacements, tableEdits);
        ZipBombGuard.apply();
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(template))) {
            List<XWPFParagraph> paragraphs = new ArrayList<>();
            collect(doc.getBodyElements(), paragraphs);
            for (XWPFHeader h : doc.getHeaderList()) collect(h.getBodyElements(), paragraphs);
            for (XWPFFooter f : doc.getFooterList()) collect(f.getBodyElements(), paragraphs);
            List<Element> stories = new ArrayList<>();
            for (XWPFHeader h : doc.getHeaderList()) stories.add((Element) h._getHdrFtr().getDomNode());
            stories.add((Element) doc.getDocument().getDomNode());
            for (XWPFFooter f : doc.getFooterList()) stories.add((Element) f._getHdrFtr().getDomNode());
            List<Map<String, Object>> edited = new ArrayList<>();
            Runnable editTables = tableEdits == null ? () -> { } : new DocxTableEdits(stories).prepare(tableEdits, edited);
            int[] counts = new int[reps.size()];
            for (XWPFParagraph p : paragraphs) {
                List<XWPFRun> runs = p.getRuns();
                if (runs.isEmpty()) continue;
                for (int i = 0; i < reps.size(); i++) {
                    counts[i] += replaceInRuns(runs.size(), k -> runs.get(k).text(),
                            (k, t) -> setDocxRunText(runs.get(k), t), reps.get(i));
                }
            }
            editTables.run();
            ByteArrayOutputStream out = new ByteArrayOutputStream(1 << 15);
            doc.write(out);
            return new Result(out.toByteArray(), textReport(reps, counts, edited));
        }
    }

    public static Result fillPptx(byte[] template, List<WriteFileArgs.Replacement> replacements) throws IOException {
        return fillPptx(template, replacements, null);
    }

    public static Result fillPptx(byte[] template, List<WriteFileArgs.Replacement> replacements,
                                  List<WriteFileArgs.TableEdit> tableEdits) throws IOException {
        List<WriteFileArgs.Replacement> reps = checked(replacements, tableEdits);
        ZipBombGuard.apply();
        try (XMLSlideShow ppt = new XMLSlideShow(new ByteArrayInputStream(template))) {
            List<XSLFTextParagraph> paragraphs = new ArrayList<>();
            for (XSLFSlide slide : ppt.getSlides()) collectSlideText(slide.getShapes(), paragraphs);
            List<Element> slides = new ArrayList<>();
            for (XSLFSlide slide : ppt.getSlides()) slides.add((Element) slide.getXmlObject().getDomNode());
            List<Map<String, Object>> edited = new ArrayList<>();
            Runnable editTables = tableEdits == null ? () -> { }
                    : new SlideTableEdits(slides, Units.toEMU(ppt.getPageSize().getHeight())).prepare(tableEdits, edited);
            int[] counts = new int[reps.size()];
            for (XSLFTextParagraph p : paragraphs) {
                List<XSLFTextRun> runs = p.getTextRuns();
                if (runs.isEmpty()) continue;
                for (int i = 0; i < reps.size(); i++) {
                    counts[i] += replaceInRuns(runs.size(), k -> runs.get(k).getRawText(),
                            (k, t) -> runs.get(k).setText(t), reps.get(i));
                }
            }
            editTables.run();
            ByteArrayOutputStream out = new ByteArrayOutputStream(1 << 15);
            ppt.write(out);
            return new Result(out.toByteArray(), textReport(reps, counts, edited));
        }
    }

    public static Result fillHwpx(byte[] template, List<WriteFileArgs.Replacement> replacements,
                                  List<WriteFileArgs.TableEdit> tableEdits) throws IOException {
        return HwpxTemplate.fill(template, checked(replacements, tableEdits), tableEdits);
    }

    public static Result fillPdf(byte[] template, List<WriteFileArgs.Field> fields, List<WriteFileArgs.TableEdit> tableEdits) throws IOException {
        return PdfForms.fill(template, fields, tableEdits);
    }

    private static List<WriteFileArgs.Replacement> checked(List<WriteFileArgs.Replacement> replacements,
                                                           List<WriteFileArgs.TableEdit> tableEdits) {
        if (replacements == null || replacements.isEmpty()) {
            if (tableEdits != null && !tableEdits.isEmpty()) return List.of();
            throw new IllegalArgumentException("A .docx, .pptx or .hwpx template needs replacements — [{find, replace}] — or tableEdits.");
        }
        for (int i = 0; i < replacements.size(); i++) {
            WriteFileArgs.Replacement r = replacements.get(i);
            if (r == null || r.find() == null || r.find().isEmpty()) {
                throw new IllegalArgumentException("replacements[" + i + "] needs a non-empty find");
            }
        }
        return replacements;
    }

    static Map<String, Object> textReport(List<WriteFileArgs.Replacement> reps, int[] counts, List<Map<String, Object>> edited) {
        Map<String, Object> report = reps.isEmpty() ? new LinkedHashMap<>() : replacementReport(reps, counts);
        if (!edited.isEmpty()) report.put("tableEdits", edited);
        return report;
    }

    private static Map<String, Object> replacementReport(List<WriteFileArgs.Replacement> reps, int[] counts) {
        List<Map<String, Object>> done = new ArrayList<>();
        List<String> notFound = new ArrayList<>();
        for (int i = 0; i < reps.size(); i++) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("find", reps.get(i).find());
            row.put("replaced", counts[i]);
            done.add(row);
            if (counts[i] == 0) {
                notFound.add(reps.get(i).find());
            }
        }
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("replacements", done);
        if (!notFound.isEmpty()) {
            report.put("notFound", notFound);
            report.put("note", "These texts are not in the template — nothing was changed for them. "
                    + "Copy the text exactly as its extracted .md shows it.");
        }
        return report;
    }

    /**
     * 한 문단의 run 들에서 {@code find} 를 바꾼다.
     *
     * @return 바꾼 곳의 수
     */
    static int replaceInRuns(int n, IntFunction<String> get, BiConsumer<Integer, String> set,
                             WriteFileArgs.Replacement rep) {
        String find = rep.find();
        String with = rep.replace() == null ? "" : rep.replace();
        // run 별로 먼저 바꾸고 이어 붙여 다시 찾으면, 바꾼 글이 find 를 품을 때 걸친 글을 놓치고 run 경계에서 새로 생긴 글을 또
        // 바꾼다 — 원래 글에서 한 번만 찾고 찾은 자리를 run 으로 되돌린다.
        String[] texts = new String[n];
        int[] starts = new int[n + 1];
        StringBuilder joined = new StringBuilder();
        for (int i = 0; i < n; i++) {
            String t = get.apply(i);
            texts[i] = t == null ? "" : t;
            starts[i] = joined.length();
            joined.append(texts[i]);
        }
        starts[n] = joined.length();
        String all = joined.toString();
        StringBuilder[] out = new StringBuilder[n];
        for (int i = 0; i < n; i++) out[i] = new StringBuilder();
        int replaced = 0;
        int pos = 0;
        for (int at = all.indexOf(find); at >= 0; at = all.indexOf(find, at + find.length())) {
            copyBack(all, pos, at, starts, out);
            out[runAt(at, starts)].append(with);
            pos = at + find.length();
            replaced++;
        }
        if (replaced == 0) return 0;
        copyBack(all, pos, all.length(), starts, out);
        for (int i = 0; i < n; i++) {
            String t = out[i].toString();
            if (!t.equals(texts[i])) set.accept(i, t);
        }
        return replaced;
    }

    private static void copyBack(String all, int from, int to, int[] starts, StringBuilder[] out) {
        for (int i = 0; i < out.length; i++) {
            int a = Math.max(from, starts[i]);
            int b = Math.min(to, starts[i + 1]);
            if (a < b) out[i].append(all, a, b);
        }
    }

    private static int runAt(int offset, int[] starts) {
        for (int i = 0; i < starts.length - 1; i++) {
            if (offset < starts[i + 1]) return i;
        }
        return starts.length - 2;
    }

    private static void setDocxRunText(XWPFRun run, String text) {
        for (int i = run.getCTR().sizeOfTArray() - 1; i >= 0; i--) {
            run.getCTR().removeT(i);
        }
        run.setText(text, 0);
    }

    private static void collect(List<IBodyElement> elements, List<XWPFParagraph> out) {
        for (IBodyElement e : elements) {
            if (e instanceof XWPFParagraph p) {
                out.add(p);
            } else if (e instanceof XWPFTable t) {
                collect(t, out);
            }
        }
    }

    private static void collect(XWPFTable table, List<XWPFParagraph> out) {
        for (XWPFTableRow row : table.getRows()) {
            for (XWPFTableCell cell : row.getTableCells()) {
                collect(cell.getBodyElements(), out);
            }
        }
    }

    private static void collectSlideText(List<XSLFShape> shapes, List<XSLFTextParagraph> out) {
        for (XSLFShape s : shapes) {
            if (s instanceof XSLFTextShape t) {
                out.addAll(t.getTextParagraphs());
            } else if (s instanceof XSLFTable table) {
                for (XSLFTableRow row : table.getRows()) {
                    for (XSLFTableCell cell : row.getCells()) {
                        out.addAll(cell.getTextParagraphs());
                    }
                }
            } else if (s instanceof XSLFGroupShape g) {
                collectSlideText(g.getShapes(), out);
            }
        }
    }
}
