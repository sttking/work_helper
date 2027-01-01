package com.daquv.quviagent.workspace;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget;
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm;
import org.apache.pdfbox.pdmodel.interactive.form.PDCheckBox;
import org.apache.pdfbox.pdmodel.interactive.form.PDChoice;
import org.apache.pdfbox.pdmodel.interactive.form.PDComboBox;
import org.apache.pdfbox.pdmodel.interactive.form.PDField;
import org.apache.pdfbox.pdmodel.interactive.form.PDListBox;
import org.apache.pdfbox.pdmodel.interactive.form.PDRadioButton;
import org.apache.pdfbox.pdmodel.interactive.form.PDTerminalField;
import org.apache.pdfbox.pdmodel.interactive.form.PDTextField;
import org.apache.pdfbox.pdmodel.interactive.form.PDVariableText;

import com.daquv.quviagent.workspace.fileextract.PdfTextExtractor;

/**
 * pdf 양식을 채운다 — 입력 칸이 있으면 그 칸을, 선으로 그린 표뿐이면 표의 빈 칸을. 있던 글은 고치지 않는다.
 *
 * <p>트랩: 양식의 입력 칸이 쓰는 글꼴에는 한글이 없는 것이 보통이다. 값만 넣고 모양을 보는 쪽에 맡기면(NeedAppearances) 대개 빈칸으로 보인다.
 * 그래서 쓴 글자만 담은 한글 글꼴로 모양까지 그려 넣는다.
 */
public final class PdfForms {

    private static final String FONT = "/fonts/NanumGothic.ttf";
    private static final COSName FONT_NAME = COSName.getPDFName("QuringForm");
    private static final Pattern FONT_IN_APPEARANCE = Pattern.compile("/(\\S+)\\s+(-?[\\d.]+)\\s+Tf");
    private static final int MAX_FIELDS = 500;
    private static final int MAX_PAGES = 300;
    /** 칸 옆의 글을 찾으려고 한꺼번에 쥐는 글자 수. */
    private static final int MAX_BESIDE_GLYPHS = 1_000_000;
    private static final float PADDING = 3f;
    private static final float LINE = 1.25f;
    private static final float SMALLEST = 5f;
    private static final float LARGEST = 12f;
    private static final float USUAL = 10f;

    private PdfForms() {}

    // ── 읽기 ──

    /** 입력 칸의 목록을 뽑은 글에 붙일 표로. 입력 칸이 없으면 빈 글. */
    static String describe(byte[] pdf) throws IOException {
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            PDAcroForm form = doc.getDocumentCatalog().getAcroForm(null);
            if (form == null) return "";
            PdfTextExtractor.requireReadableSize(doc);
            Map<COSDictionary, Integer> pages = widgetPages(doc);
            Map<Integer, List<PdfCells.Glyph>> glyphs = new HashMap<>();
            StringBuilder out = new StringBuilder();
            int listed = 0;
            int held = 0;
            for (PDField field : form.getFieldTree()) {
                if (!(field instanceof PDTerminalField)) continue;
                if (listed++ == 0) {
                    out.append("## Form fields\n\nThe values of the fields are here and not in the text above. WriteFile fills them with `fields`.\n\n"
                            + "| name | kind | value | takes | page | beside it |\n|---|---|---|---|---|---|\n");
                }
                if (listed > MAX_FIELDS) {
                    out.append("\nMore fields follow; only the first ").append(MAX_FIELDS).append(" are listed.\n");
                    break;
                }
                PDAnnotationWidget widget = field.getWidgets().isEmpty() ? null : field.getWidgets().get(0);
                Integer page = widget == null ? null : pages.get(widget.getCOSObject());
                String beside = field.getAlternateFieldName();
                if ((beside == null || beside.isBlank()) && page != null && widget.getRectangle() != null && page < MAX_PAGES) {
                    if (!glyphs.containsKey(page) && held < MAX_BESIDE_GLYPHS) {
                        glyphs.put(page, PdfCells.glyphs(doc, page));
                        held += glyphs.get(page).size();
                    }
                    beside = beside(glyphs.getOrDefault(page, List.of()), widget.getRectangle());
                }
                for (Object cell : new Object[] {field.getFullyQualifiedName(), kind(field), field.getValueAsString(), takes(field),
                        page == null ? "" : page + 1, beside}) {
                    out.append("| ").append(cell == null ? "" : String.valueOf(cell).replace("|", "\\|").replaceAll("\\s+", " ").strip()).append(' ');
                }
                out.append("|\n");
            }
            return out.toString();
        }
    }

    private static Map<COSDictionary, Integer> widgetPages(PDDocument doc) {
        Map<COSDictionary, Integer> out = new IdentityHashMap<>();
        int number = 0;
        for (PDPage page : doc.getPages()) {
            COSBase annotations = page.getCOSObject().getDictionaryObject(COSName.ANNOTS);
            if (annotations instanceof COSArray list) {
                for (int i = 0; i < list.size(); i++) if (list.getObject(i) instanceof COSDictionary d) out.put(d, number);
            }
            number++;
        }
        return out;
    }

    // 이름이 Text1 같은 칸이 많다 — 같은 줄의 왼쪽 글, 없으면 바로 위의 글이 무엇을 적는 칸인지 말해 준다.
    private static String beside(List<PdfCells.Glyph> glyphs, PDRectangle at) {
        StringBuilder left = new StringBuilder();
        StringBuilder above = new StringBuilder();
        for (PdfCells.Glyph g : glyphs) {
            if (g.x() < at.getLowerLeftX() && g.x() > at.getLowerLeftX() - 200 && g.y() > at.getLowerLeftY() - 2 && g.y() < at.getUpperRightY() + 2) {
                left.append(g.text());
            } else if (g.x() > at.getLowerLeftX() - 5 && g.x() < at.getUpperRightX() && g.y() > at.getUpperRightY() && g.y() < at.getUpperRightY() + 20) {
                above.append(g.text());
            }
        }
        String text = (left.toString().isBlank() ? above : left).toString().replaceAll("\\s+", " ").strip();
        return text.length() > 60 ? text.substring(text.length() - 60) : text;
    }

    private static String kind(PDField field) {
        String kind = field instanceof PDTextField t ? t.isMultiline() ? "text, several lines" : "text"
                : field instanceof PDCheckBox ? "check box" : field instanceof PDRadioButton ? "one of several"
                : field instanceof PDChoice ? "list" : "not filled here";
        return field.isReadOnly() ? kind + ", read-only" : kind;
    }

    private static String takes(PDField field) {
        if (field instanceof PDTextField t) return t.getMaxLen() > 0 ? "at most " + t.getMaxLen() + " characters" : "";
        if (field instanceof PDCheckBox) return "true or false";
        List<String> options = options(field);
        return options.isEmpty() ? "" : String.join(", ", options.subList(0, Math.min(50, options.size())));
    }

    private static List<String> options(PDField field) {
        if (field instanceof PDRadioButton r) return r.getExportValues().isEmpty() ? List.copyOf(r.getOnValues()) : r.getExportValues();
        return field instanceof PDChoice c ? c.getOptionsDisplayValues() : List.of();
    }

    // ── 채우기 ──

    /** 자리를 모두 찾아 본 다음에 쓴다 — 하나라도 못 쓰면 아무것도 쓰지 않는다. */
    static WorkspaceTemplateFiller.Result fill(byte[] template, List<WriteFileArgs.Field> fields, List<WriteFileArgs.TableEdit> tableEdits)
            throws IOException {
        boolean hasFields = fields != null && !fields.isEmpty();
        boolean hasCells = tableEdits != null && !tableEdits.isEmpty();
        if (!hasFields && !hasCells) {
            throw new IllegalArgumentException("A .pdf template needs fields — [{name, value}], where its .md lists form fields — or tableEdits with "
                    + "set_cell, which writes into a blank cell of a table drawn with lines.");
        }
        try (PDDocument doc = Loader.loadPDF(template)) {
            if (doc.isEncrypted()) {
                throw new IllegalArgumentException("The template is protected against changes — ask for a copy without the protection.");
            }
            if (!doc.getSignatureDictionaries().isEmpty()) {
                throw new IllegalArgumentException("The template is digitally signed, and writing into it would break the signature — ask for the unsigned form.");
            }
            PdfTextExtractor.requireReadableSize(doc);
            Map<String, Object> report = new LinkedHashMap<>();
            if (hasFields) fillFields(doc, fields, report);
            if (hasCells) fillCells(doc, tableEdits, report);
            ByteArrayOutputStream out = new ByteArrayOutputStream(template.length + (1 << 16));
            doc.save(out);
            return new WorkspaceTemplateFiller.Result(out.toByteArray(), report);
        } catch (InvalidPasswordException e) {
            throw new IllegalArgumentException("The template is password-protected — ask for a copy without the password.", e);
        }
    }

    private static PDType0Font font(PDDocument doc) throws IOException {
        try (InputStream in = PdfForms.class.getResourceAsStream(FONT)) {
            if (in == null) throw new IOException("the form font is not in this build");
            return PDType0Font.load(doc, in, true);
        }
    }

    private static void fillFields(PDDocument doc, List<WriteFileArgs.Field> fields, Map<String, Object> report) throws IOException {
        PDAcroForm form = doc.getDocumentCatalog().getAcroForm(null);
        if (form == null || form.getFields().isEmpty()) {
            throw new IllegalArgumentException("The template has no form fields — write into a blank cell of a table drawn with lines with tableEdits (set_cell).");
        }
        Fields to = new Fields(doc, form);
        Set<PDField> written = new LinkedHashSet<>();
        List<String> cutOff = new ArrayList<>();
        for (int i = 0; i < fields.size(); i++) {
            WriteFileArgs.Field edit = fields.get(i);
            String path = "fields[" + i + "]";
            if (edit == null || edit.name() == null || edit.name().isBlank()) throw new IllegalArgumentException(path + " needs name");
            PDField field = form.getField(edit.name());
            if (!(field instanceof PDTerminalField)) {
                throw new IllegalArgumentException(path + ": the template has no field '" + edit.name() + "' — its .md lists them under Form fields");
            }
            if (field.isReadOnly()) throw new IllegalArgumentException(path + ": '" + edit.name() + "' is read-only in the form");
            if (!to.set(field, edit.value(), path)) cutOff.add(edit.name());
            written.add(field);
        }
        to.finish(written);
        report.put("fieldsSet", written.size());
        if (!cutOff.isEmpty()) report.put("textCutOff", cutOff);
        // 계산 스크립트는 Acrobat 만 돌린다 — 여기서는 옛 합계가 남는다.
        COSBase order = form.getCOSObject().getDictionaryObject(COSName.getPDFName("CO"));
        if (order instanceof COSArray calculated) {
            List<String> stale = new ArrayList<>();
            Set<COSDictionary> own = Collections.newSetFromMap(new IdentityHashMap<>());
            for (int i = 0; i < calculated.size(); i++) if (calculated.getObject(i) instanceof COSDictionary d) own.add(d);
            for (PDField f : form.getFieldTree()) if (own.contains(f.getCOSObject()) && !written.contains(f)) stale.add(f.getFullyQualifiedName());
            if (!stale.isEmpty()) report.put("notCalculated", stale.subList(0, Math.min(stale.size(), WorkspaceTemplateFiller.MAX_LISTED)));
        }
    }

    /** 입력 칸들에 값을 넣고 모양을 그린다. */
    private static final class Fields {
        private final PDAcroForm form;
        private final PDType0Font font;

        Fields(PDDocument doc, PDAcroForm form) throws IOException {
            this.form = form;
            this.font = font(doc);
            if (form.getDefaultResources() == null) form.setDefaultResources(new PDResources());
            // 트랩: 이름으로만 달아 두면 PDFBox 가 칸을 그릴 때 사전에서 글꼴을 다시 만드는데, 글자를 아직 담지 않은 때라 서버에 깔린 같은
            // 이름의 글꼴로 대신한다 — 깔린 것이 없으면 글자가 없다. 이 글꼴을 그대로 쓰게 문서의 캐시에 둔다.
            COSObject held = new COSObject(font.getCOSObject());
            COSDictionary resources = form.getDefaultResources().getCOSObject();
            COSDictionary fonts = resources.getCOSDictionary(COSName.FONT);
            if (fonts == null) {
                fonts = new COSDictionary();
                resources.setItem(COSName.FONT, fonts);
            }
            fonts.setItem(FONT_NAME, held);
            doc.getResourceCache().put(held, font);
        }

        /** @return 칸보다 긴 글이면 false — 글은 값에 다 있고 보이는 것만 잘린다 */
        boolean set(PDField field, Object value, String path) throws IOException {
            String text = value == null ? "" : value instanceof Double d && d == Math.rint(d) && Math.abs(d) < 1e15
                    ? String.valueOf(d.longValue()) : String.valueOf(value);
            String name = field.getFullyQualifiedName();
            if (field instanceof PDCheckBox box) {
                boolean on = "true".equalsIgnoreCase(text) || text.equals(box.getOnValue());
                if (!on && !text.isEmpty() && !"false".equalsIgnoreCase(text) && !"Off".equals(text)) {
                    throw new IllegalArgumentException(path + ": '" + name + "' is a check box and takes true or false");
                }
                if (on) box.check();
                else box.unCheck();
                return true;
            }
            if (field instanceof PDRadioButton || field instanceof PDChoice) {
                List<String> options = options(field);
                boolean own = field instanceof PDComboBox combo && combo.isEdit();
                if (!text.isEmpty() && !own && !options.contains(text)) {
                    throw new IllegalArgumentException(path + ": '" + name + "' takes one of " + options.subList(0, Math.min(50, options.size())));
                }
                if (field instanceof PDRadioButton radio) {
                    radio.setValue(text.isEmpty() ? "Off" : text);
                    return true;
                }
                PDChoice choice = (PDChoice) field;
                int at = options.indexOf(text);
                return drawn(choice, text, List.of(at < 0 ? text : choice.getOptionsExportValues().get(at)));
            }
            if (!(field instanceof PDTextField input)) {
                throw new IllegalArgumentException(path + ": '" + name + "' is a signature or a button, which is not filled here");
            }
            text = plain(text);
            if (input.getMaxLen() > 0 && text.codePointCount(0, text.length()) > input.getMaxLen()) {
                throw new IllegalArgumentException(path + ": '" + name + "' takes at most " + input.getMaxLen() + " characters");
            }
            return drawn(input, input.isMultiline() ? text : text.replace('\n', ' '), null);
        }

        // 칸이 쓰던 글꼴에 없는 글자는 우리 글꼴로 그린다. 칸의 글꼴 설정은 되돌려, 사람이 다시 고칠 때는 보는 프로그램이 제 글꼴로 그리게 한다.
        private boolean drawn(PDVariableText field, String text, List<String> exports) throws IOException {
            String appearance = field.getDefaultAppearance();
            Matcher m = FONT_IN_APPEARANCE.matcher(appearance == null ? "" : appearance);
            boolean named = m.find();
            float size = named ? Float.parseFloat(m.group(2)) : 0;
            // 펼친 목록은 고른 것만이 아니라 모든 항목을 그린다.
            String shown = field instanceof PDListBox list ? String.join("", list.getOptionsDisplayValues()) : text;
            PDFont used = named ? held(m.group(1), shown) : null;
            List<COSDictionary> changed = new ArrayList<>();
            List<COSBase> before = new ArrayList<>();
            if (used == null) {
                used = font;
                requireGlyphs(font, shown);
                shown.codePoints().forEach(font::addToSubset);
                Set<COSDictionary> places = Collections.newSetFromMap(new IdentityHashMap<>());
                places.add(field.getCOSObject());
                field.getWidgets().forEach(w -> places.add(w.getCOSObject()));
                for (COSDictionary at : places) {
                    COSBase own = at.getItem(COSName.DA);
                    if (own == null && at != field.getCOSObject()) continue;
                    changed.add(at);
                    before.add(own);
                    String old = own == null ? appearance : at.getString(COSName.DA);
                    Matcher f = FONT_IN_APPEARANCE.matcher(old == null ? "" : old);
                    at.setString(COSName.DA, f.find() ? f.replaceFirst("/" + FONT_NAME.getName() + " $2 Tf") : "/" + FONT_NAME.getName() + " 0 Tf 0 g");
                }
            }
            field.getCOSObject().removeItem(COSName.RV);
            if (field instanceof PDChoice choice) {
                if (exports.size() == 1) choice.setValue(exports.get(0));
                else choice.setValue(exports);
            } else ((PDTextField) field).setValue(text);
            for (int i = 0; i < changed.size(); i++) {
                if (before.get(i) == null) changed.get(i).removeItem(COSName.DA);
                else changed.get(i).setItem(COSName.DA, before.get(i));
            }
            boolean oneLine = !(field instanceof PDTextField t && t.isMultiline());
            if (!oneLine || size <= 0 || text.isEmpty()) return true;
            float wide = used.getStringWidth(text) / 1000 * size;
            return field.getWidgets().stream().allMatch(w -> w.getRectangle() == null || wide <= w.getRectangle().getWidth() - 2);
        }

        /** 칸이 쓰던 글꼴 — 영문·숫자만 믿는다. 부분만 담긴 글꼴은 없는 글자를 말없이 빈칸으로 그린다. */
        private PDFont held(String name, String text) {
            if (!text.chars().allMatch(c -> c == '\n' || c >= 0x20 && c < 0x7f)) return null;
            try {
                PDFont own = form.getDefaultResources().getFont(COSName.getPDFName(name));
                if (own == null || own instanceof PDType0Font || own.getName() != null && own.getName().indexOf('+') == 6) return null;
                own.encode(text.replace("\n", ""));
                return own;
            } catch (IOException | RuntimeException e) {
                return null;
            }
        }

        void finish(Set<PDField> written) throws IOException {
            // 모양을 보는 쪽에 맡기던 양식이면, 손대지 않은 칸의 모양도 여기서 그려야 값이 사라져 보이지 않는다.
            if (form.getNeedAppearances()) {
                for (PDField field : form.getFieldTree()) {
                    if (written.contains(field) || !(field instanceof PDTextField || field instanceof PDChoice)) continue;
                    if (field.getWidgets().stream().allMatch(w -> w.getNormalAppearanceStream() != null)) continue;
                    if (field instanceof PDTextField t) {
                        if (!t.getValue().isEmpty()) drawn(t, plain(t.getValue()), null);
                        continue;
                    }
                    PDChoice choice = (PDChoice) field;
                    List<String> values = choice.getValue();
                    if (values.isEmpty()) continue;
                    int at = choice.getOptionsExportValues().indexOf(values.get(0));
                    drawn(choice, at < 0 ? values.get(0) : choice.getOptionsDisplayValues().get(at), values);
                }
                form.setNeedAppearances(false);
            }
            // XFA 가 남으면 Acrobat 은 거기 든 옛 값을 보인다.
            form.getCOSObject().removeItem(COSName.XFA);
            font.subset();
        }
    }

    private static String plain(String text) {
        return text.replace("\r\n", "\n").replace('\r', '\n').replace('\t', ' ').replaceAll("[\\p{Cntrl}&&[^\\n]]", "");
    }

    private static void requireGlyphs(PDType0Font font, String text) throws IOException {
        Set<String> missing = new LinkedHashSet<>();
        for (int cp : text.codePoints().filter(c -> c != '\n').distinct().toArray()) {
            String one = Character.toString(cp);
            try {
                font.encode(one);
            } catch (IllegalArgumentException e) {
                missing.add(one);
            }
        }
        if (!missing.isEmpty()) {
            throw new IllegalArgumentException("The form font has no " + String.join(" ", missing) + " — write it another way.");
        }
    }

    // ── 선으로 그린 표 ──

    private record Target(int page, PdfCells.Box label, PdfCells.Box to, String text) {}

    private static void fillCells(PDDocument doc, List<WriteFileArgs.TableEdit> edits, Map<String, Object> report) throws IOException {
        List<PdfCells> pages = new ArrayList<>();
        List<Integer> turned = new ArrayList<>();
        for (int p = 0; p < Math.min(MAX_PAGES, doc.getNumberOfPages()); p++) {
            boolean upright = doc.getPage(p).getRotation() % 360 == 0;
            if (!upright) turned.add(p + 1);
            pages.add(upright ? PdfCells.of(doc.getPage(p), PdfCells.glyphs(doc, p)) : null);
        }
        List<Target> targets = new ArrayList<>();
        for (int i = 0; i < edits.size(); i++) {
            Target t = find(pages, turned, edits.get(i), "tableEdits[" + i + "]");
            if (targets.stream().anyMatch(o -> o.to() == t.to())) {
                throw new IllegalArgumentException("tableEdits[" + i + "]: an earlier edit of this call writes into the same cell");
            }
            targets.add(t);
        }
        PDType0Font font = font(doc);
        List<Map<String, Object>> done = new ArrayList<>();
        for (int i = 0; i < targets.size(); i++) {
            Target t = targets.get(i);
            requireGlyphs(font, t.text());
            float size = Math.min(LARGEST, Math.max(SMALLEST, t.label().size() == 0 ? USUAL : t.label().size()));
            List<String> lines = wrapped(font, t.text(), size, t.to().width() - 2 * PADDING);
            while (size > SMALLEST && lines.size() * size * LINE > t.to().height()) {
                size = Math.max(SMALLEST, size - 0.5f);
                lines = wrapped(font, t.text(), size, t.to().width() - 2 * PADDING);
            }
            if (lines.size() * size * LINE > t.to().height() + 1) {
                throw new IllegalArgumentException("tableEdits[" + i + "]: the text does not fit into that cell (" + Math.round(t.to().width()) + " by "
                        + Math.round(t.to().height()) + " points) even at the smallest size — shorten it");
            }
            write(doc, t, font, size, lines);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("page", t.page() + 1);
            row.put("fontSize", size);
            row.put("lines", lines.size());
            done.add(row);
        }
        report.put("tableEdits", done);
    }

    private static Target find(List<PdfCells> pages, List<Integer> turned, WriteFileArgs.TableEdit edit, String path) {
        if (edit == null || !TableEdits.SET_CELL.equals(edit.op())) {
            throw new IllegalArgumentException(path + ".op must be set_cell — rows and columns are not put into a .pdf");
        }
        String wanted = edit.cell() == null ? "" : squeezed(edit.cell());
        if (wanted.isEmpty()) throw new IllegalArgumentException(path + " needs cell — the whole text of a table cell as the template's .md shows it");
        if (edit.text() == null || edit.text().isBlank()) throw new IllegalArgumentException(path + " needs text");
        record Found(int page, PdfCells.Box box) {}
        List<Found> found = new ArrayList<>();
        List<String> seen = new ArrayList<>();
        for (int p = 0; p < pages.size(); p++) {
            if (pages.get(p) == null) continue;
            for (PdfCells.Box box : pages.get(p).boxes()) {
                if (squeezed(box.text()).equals(wanted)) found.add(new Found(p, box));
                else if (!box.text().isEmpty() && box.text().length() <= 30 && seen.size() < WorkspaceTemplateFiller.MAX_LISTED) seen.add(box.text());
            }
        }
        if (found.isEmpty()) {
            throw new IllegalArgumentException(path + ": no cell of a table drawn with lines reads '" + edit.cell() + "' as a whole — "
                    + (seen.isEmpty() ? "the template has no such table" : "cells there read " + seen)
                    + (turned.isEmpty() ? "" : "; pages turned sideways are not read: " + turned));
        }
        if (found.size() > 1 && edit.nth() == null) {
            throw new IllegalArgumentException(path + ": " + found.size() + " cells read '" + edit.cell() + "' (pages "
                    + found.stream().limit(10).map(f -> f.page() + 1).toList() + ") — name one with nth (from 1)");
        }
        int nth = edit.nth() == null ? 1 : edit.nth();
        if (nth < 1 || nth > found.size()) throw new IllegalArgumentException(path + ".nth is 1 to " + found.size() + " for '" + edit.cell() + "'");
        Found from = found.get(nth - 1);
        PdfCells.Box to = pages.get(from.page()).moved(from.box(), edit.right() == null ? 0 : edit.right(), edit.down() == null ? 0 : edit.down());
        if (to == null) throw new IllegalArgumentException(path + ": right " + edit.right() + ", down " + edit.down() + " leaves the table");
        if (!to.text().isEmpty()) {
            throw new IllegalArgumentException(path + ": that cell already reads '" + (to.text().length() > 60 ? to.text().substring(0, 60) + "…" : to.text())
                    + "' — text of a .pdf is not replaced, only a blank cell is written");
        }
        return new Target(from.page(), from.box(), to, plain(edit.text()));
    }

    // 한글로 만든 양식은 칸에 맞추려고 "성      명" 처럼 벌려 적는다.
    private static String squeezed(String text) {
        return text.replaceAll("[\\s\\u00a0\\u3000]+", "");
    }

    private static List<String> wrapped(PDFont font, String text, float size, float width) throws IOException {
        List<String> out = new ArrayList<>();
        for (String paragraph : text.split("\n", -1)) {
            StringBuilder line = new StringBuilder();
            float wide = 0;
            for (int cp : paragraph.codePoints().toArray()) {
                float one = font.getStringWidth(Character.toString(cp)) / 1000 * size;
                if (wide + one > width && !line.isEmpty()) {
                    int space = line.lastIndexOf(" ");
                    String rest = cp == ' ' || space <= 0 ? "" : line.substring(space + 1);
                    out.add(line.substring(0, line.length() - rest.length()).stripTrailing());
                    line = new StringBuilder(rest);
                    wide = rest.isEmpty() ? 0 : font.getStringWidth(rest) / 1000 * size;
                    if (cp == ' ') continue;
                }
                line.appendCodePoint(cp);
                wide += one;
            }
            out.add(line.toString());
        }
        return out;
    }

    private static void write(PDDocument doc, Target t, PDFont font, float size, List<String> lines) throws IOException {
        float high = lines.size() * size * LINE;
        float baseline = t.to().bottom() + (t.to().height() + high) / 2 - size * (LINE + 0.7f) / 2 - size * 0.1f;
        try (PDPageContentStream out = new PDPageContentStream(doc, doc.getPage(t.page()), PDPageContentStream.AppendMode.APPEND, true, true)) {
            out.beginText();
            out.setFont(font, size);
            out.newLineAtOffset(t.to().left() + PADDING, baseline);
            for (String line : lines) {
                out.showText(line);
                out.newLineAtOffset(0, -size * LINE);
            }
            out.endText();
        }
    }
}
