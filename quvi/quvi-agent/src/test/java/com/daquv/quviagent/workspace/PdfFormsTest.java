package com.daquv.quviagent.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.apache.fontbox.FontBoxFont;
import org.apache.fontbox.ttf.TrueTypeFont;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.font.CIDFontMapping;
import org.apache.pdfbox.pdmodel.font.FontMapper;
import org.apache.pdfbox.pdmodel.font.FontMappers;
import org.apache.pdfbox.pdmodel.font.FontMapping;
import org.apache.pdfbox.pdmodel.font.PDCIDSystemInfo;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDFontDescriptor;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAppearanceDictionary;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAppearanceEntry;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream;
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm;
import org.apache.pdfbox.pdmodel.interactive.form.PDCheckBox;
import org.apache.pdfbox.pdmodel.interactive.form.PDComboBox;
import org.apache.pdfbox.pdmodel.interactive.form.PDField;
import org.apache.pdfbox.pdmodel.interactive.form.PDListBox;
import org.apache.pdfbox.pdmodel.interactive.form.PDTextField;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.runtime.tool.WriteFileTool;
import com.daquv.quviagent.workspace.WriteFileArgs.Field;
import com.daquv.quviagent.workspace.WriteFileArgs.TableEdit;

/**
 * pdf 양식의 입력 칸과, 선으로 그린 표의 빈 칸을 채운다. regression — 한글을 넣은 입력 칸이 빈칸으로 보였다.
 *
 * Rule: SBX-I26
 */
class PdfFormsTest {

    // ── 입력 칸 ──

    @Test
    void koreanPutIntoAFieldIsDrawn_andTheFieldKeepsItsOwnFontForLaterTyping() throws IOException {
        byte[] form = fieldForm(true);
        WorkspaceTemplateFiller.Result r = PdfForms.fill(form, List.of(new Field("name", "홍길동"), new Field("agree", true),
                new Field("unit", "영업팀"), new Field("code", "A-01")), null);

        assertThat(r.report()).containsEntry("fieldsSet", 4).doesNotContainKeys("textCutOff", "notCalculated");
        try (PDDocument doc = Loader.loadPDF(r.bytes())) {
            PDAcroForm acro = doc.getDocumentCatalog().getAcroForm(null);
            assertThat(acro.getField("name").getValueAsString()).isEqualTo("홍길동");
            assertThat(((PDTextField) acro.getField("name")).getDefaultAppearance()).contains("/Helv");
            assertThat(((PDCheckBox) acro.getField("agree")).isChecked()).isTrue();
            assertThat(acro.getField("unit").getValueAsString()).contains("S");
            assertThat(acro.getNeedAppearances()).isFalse();
            // 손대지 않은 칸의 값도 보인다 — 모양을 보는 쪽에 맡기던 양식이다.
            for (String name : List.of("name", "unit", "code", "kept")) assertThat(ink(doc, acro.getField(name))).as(name).isGreaterThan(20);
            assertThat(ink(doc, acro.getField("empty"))).isZero();
        }
        // 쓴 글자만 담는다 — 글꼴 전체는 4.7MB 다.
        assertThat(r.bytes().length - form.length).isLessThan(100_000);
    }

    @Test
    void theFontOfTheServerIsNeverAskedFor_alsoWhenAFilledFormIsFilledAgain() throws IOException {
        FontMapper before = FontMappers.instance();
        FontMappers.set(new WithoutNanum(before));
        try {
            byte[] once = PdfForms.fill(fieldForm(false), List.of(new Field("name", "홍길동")), null).bytes();
            byte[] twice = PdfForms.fill(once, List.of(new Field("name", "서울시")), null).bytes();
            for (byte[] filled : List.of(once, twice)) {
                try (PDDocument doc = Loader.loadPDF(filled)) {
                    assertThat(ink(doc, doc.getDocumentCatalog().getAcroForm(null).getField("name"))).isGreaterThan(20);
                }
            }
        } finally {
            FontMappers.set(before);
        }
    }

    @Test
    void untouchedListsOfAFormThatLeftDrawingToTheViewerStayVisible() throws IOException {
        byte[] form;
        try (PDDocument doc = Loader.loadPDF(fieldForm(true))) {
            PDAcroForm acro = doc.getDocumentCatalog().getAcroForm(null);
            acro.getField("unit").getCOSObject().setString(COSName.V, "S");
            PDListBox list = new PDListBox(acro);
            list.setPartialName("list");
            list.setMultiSelect(true);
            list.setOptions(List.of("a", "b"), List.of("서울", "부산"));
            COSArray both = new COSArray();
            both.add(new COSString("a"));
            both.add(new COSString("b"));
            list.getCOSObject().setItem(COSName.V, both);
            PDAnnotationWidget w = list.getWidgets().get(0);
            w.setRectangle(new PDRectangle(120, 400, 150, 60));
            w.setPage(doc.getPage(0));
            doc.getPage(0).getAnnotations().add(w);
            List<PDField> all = new ArrayList<>(acro.getFields());
            all.add(list);
            acro.setFields(all);
            form = bytes(doc);
        }
        try (PDDocument doc = Loader.loadPDF(PdfForms.fill(form, List.of(new Field("name", "x")), null).bytes())) {
            PDAcroForm acro = doc.getDocumentCatalog().getAcroForm(null);
            assertThat(ink(doc, acro.getField("unit"))).isGreaterThan(20);
            assertThat(ink(doc, acro.getField("list"))).isGreaterThan(20);
            assertThat(((PDListBox) acro.getField("list")).getValue()).containsExactly("a", "b");
        }
    }

    @Test
    void aPageOrAStreamPastTheReadLimitsIsNotReadForItsFields() throws IOException {
        assertThatThrownBy(() -> PdfForms.describe(withPageText("(" + "a".repeat(1000) + ") Tj\n", 201)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("characters");
        assertThatThrownBy(() -> PdfForms.describe(withPageText(" ".repeat(1 << 20), 129)))
                .isInstanceOf(IOException.class).hasMessageContaining("decompression bomb");
    }

    @Test
    void theExtractListsTheFieldsWithWhatStandsBesideThem() throws IOException {
        String text = PdfForms.describe(fieldForm(false));

        assertThat(text).contains("## Form fields")
                .contains("| name | text |  |  | 1 | Name |")
                .contains("| kept | text | old |").contains("| agree | check box |").contains("true or false")
                .contains("영업팀, 관리팀").contains("at most 4 characters");
        assertThat(PdfForms.describe(ruled(new String[][] {{"성명", ""}}, false))).isEmpty();
    }

    @Test
    void aValueAFieldCannotTakeLeavesNothingWritten() throws IOException {
        byte[] form = fieldForm(false);
        refused(form, new Field("nmae", "x"), "no field 'nmae'");
        refused(form, new Field("agree", "maybe"), "takes true or false");
        refused(form, new Field("unit", "없는 팀"), "takes one of [영업팀, 관리팀]");
        refused(form, new Field("code", "12345"), "at most 4 characters");
        refused(form, new Field("name", "\uD83D\uDE00"), "has no");
    }

    @Test
    void textWiderThanItsFieldAndATotalLeftOldAreSaid() throws IOException {
        byte[] form = fieldForm(false);
        try (PDDocument doc = Loader.loadPDF(form)) {
            PDAcroForm acro = doc.getDocumentCatalog().getAcroForm(null);
            COSArray order = new COSArray();
            order.add(acro.getField("kept").getCOSObject());
            acro.getCOSObject().setItem(COSName.getPDFName("CO"), order);
            form = bytes(doc);
        }
        assertThat(PdfForms.fill(form, List.of(new Field("name", "가".repeat(60))), null).report())
                .containsEntry("textCutOff", List.of("name")).containsEntry("notCalculated", List.of("kept"));
    }

    @Test
    void aProtectedTemplateIsNotOpenedUp() throws IOException {
        byte[] form;
        try (PDDocument doc = Loader.loadPDF(fieldForm(false))) {
            AccessPermission may = new AccessPermission();
            may.setCanModify(false);
            doc.protect(new StandardProtectionPolicy("owner", "", may));
            form = bytes(doc);
        }
        refused(form, new Field("name", "x"), "protected against changes");
    }

    // ── 선으로 그린 표 ──

    @Test
    void aBlankCellIsWrittenBesideItsLabel_alsoWhereTheOuterLinesAreMissing() throws IOException {
        for (boolean open : new boolean[] {false, true}) {
            byte[] form = ruled(new String[][] {{"성      명", "", "연락처", ""}, {"주소", "", ">", ">"}}, open);
            WorkspaceTemplateFiller.Result r = PdfForms.fill(form, null, List.of(cell("성 명", 1, 0, "홍길동"), cell("주소", 1, 0, "서울시 어느 구"),
                    cell("성명", 3, 0, "02-000-0000")));

            try (PDDocument doc = Loader.loadPDF(r.bytes())) {
                List<PdfCells.Box> boxes = PdfCells.of(doc.getPage(0), PdfCells.glyphs(doc, 0)).boxes();
                assertThat(boxes).extracting(b -> b.text().replace(" ", "")).as("open sides: " + open)
                        .containsExactly("성명", "홍길동", "연락처", "02-000-0000", "주소", "서울시어느구");
                assertThat(new PDFTextStripper().getText(doc)).contains("홍길동").contains("서울시 어느 구");
            }
        }
    }

    @Test
    void aLongTextIsWrappedAndMadeSmaller_andOneThatCannotFitIsRefused() throws IOException {
        byte[] form = ruled(new String[][] {{"사유", ""}}, false);
        Map<?, ?> done = (Map<?, ?>) ((List<?>) PdfForms.fill(form, null, List.of(cell("사유", 1, 0, "현장 방문이 하루 늦어짐 ".repeat(4)))).report()
                .get("tableEdits")).get(0);
        assertThat((Integer) done.get("lines")).isGreaterThan(1);
        assertThat((Float) done.get("fontSize")).isLessThan(10f);

        assertThatThrownBy(() -> PdfForms.fill(form, null, List.of(cell("사유", 1, 0, "가".repeat(2000))))).hasMessageContaining("does not fit");
    }

    @Test
    void whatStandsInThePdfIsNotWrittenOver_andAPlaceThatIsNotThereIsSaid() throws IOException {
        byte[] form = ruled(new String[][] {{"성명", "", "성명", ""}, {"구분", "가", "나", ""}}, false);
        assertThatThrownBy(() -> PdfForms.fill(form, null, List.of(cell("구분", 1, 0, "다")))).hasMessageContaining("already reads '가'");
        assertThatThrownBy(() -> PdfForms.fill(form, null, List.of(cell("성명", 1, 0, "다")))).hasMessageContaining("2 cells read '성명'");
        assertThatThrownBy(() -> PdfForms.fill(form, null, List.of(cell("이름", 1, 0, "다")))).hasMessageContaining("구분");
        assertThatThrownBy(() -> PdfForms.fill(form, null, List.of(cell("구분", 4, 0, "다")))).hasMessageContaining("leaves the table");
        assertThatThrownBy(() -> PdfForms.fill(form, null, List.of(new TableEdit("insert_row", "구분", null, null, null, null, null, null))))
                .hasMessageContaining("set_cell");
        assertThatThrownBy(() -> PdfForms.fill(form, null, null)).hasMessageContaining("fields");
        assertThatThrownBy(() -> PdfForms.fill(form, List.of(new Field("x", "y")), null)).hasMessageContaining("no form fields");
    }

    // ── 도구를 거쳐 ──

    @Test
    void theToolFillsAPdfTemplate_andItsExtractShowsWhatWasWritten(@TempDir Path root) throws IOException {
        SessionWorkspaceService files = SessionWorkspaceService.at(root, 1 << 20, 7);
        files.write("u1", "c1", "outputs/form.pdf", fieldForm(false));
        WriteFileTool tool = new WriteFileTool(files, "u1", "c1");
        assertThat(tool.execute(null, "t1", "WriteFile", Map.of("name", "done.pdf", "template", "outputs/form.pdf", "fields",
                List.of(Map.of("name", "name", "value", "홍길동"))))).contains("\"success\":true").contains("fieldsSet");
        assertThat(PdfForms.describe(Files.readAllBytes(files.resolve("u1", "c1", "outputs/done.pdf").orElseThrow()))).contains("| name | text | 홍길동 |");

        assertThat(tool.execute(null, "t2", "WriteFile", Map.of("name", "done.pdf", "template", "outputs/form.pdf", "replacements",
                List.of(Map.of("find", "a", "replace", "b"))))).contains("fields and tableEdits");
        assertThat(tool.execute(null, "t3", "WriteFile", Map.of("name", "new.pdf", "fields", List.of(Map.of("name", "a", "value", "b")))))
                .contains("fills a .pdf form given as template");
    }

    // ── 만들기 ──

    private static TableEdit cell(String cell, int right, int down, String text) {
        return new TableEdit("set_cell", cell, null, right, down, null, null, text);
    }

    private static void refused(byte[] form, Field field, String why) {
        assertThatThrownBy(() -> PdfForms.fill(form, List.of(new Field("name", "x"), field), null)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(why);
    }

    private static byte[] bytes(PDDocument doc) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        doc.save(out);
        return out.toByteArray();
    }

    /** 입력 칸이 있는 양식의 첫 쪽을 {@code piece} 를 되풀이한 것으로 바꾼다. */
    private static byte[] withPageText(String piece, int times) throws IOException {
        try (PDDocument doc = Loader.loadPDF(fieldForm(false))) {
            PDStream content = new PDStream(doc);
            try (OutputStream out = content.createOutputStream(COSName.FLATE_DECODE)) {
                out.write("BT /F1 1 Tf 60 700 Td\n".getBytes(StandardCharsets.US_ASCII));
                byte[] one = piece.getBytes(StandardCharsets.US_ASCII);
                for (int i = 0; i < times; i++) out.write(one);
                out.write("ET".getBytes(StandardCharsets.US_ASCII));
            }
            doc.getPage(0).setContents(content);
            return bytes(doc);
        }
    }

    /** 나눔고딕이 깔리지 않은 서버 — 찾으면 실패한다. */
    private record WithoutNanum(FontMapper rest) implements FontMapper {
        private static void refuse(String name) {
            if (name != null && name.contains("Nanum")) throw new AssertionError("asked the server for " + name);
        }

        @Override
        public FontMapping<TrueTypeFont> getTrueTypeFont(String name, PDFontDescriptor descriptor) {
            refuse(name);
            return rest.getTrueTypeFont(name, descriptor);
        }

        @Override
        public FontMapping<FontBoxFont> getFontBoxFont(String name, PDFontDescriptor descriptor) {
            refuse(name);
            return rest.getFontBoxFont(name, descriptor);
        }

        @Override
        public CIDFontMapping getCIDFont(String name, PDFontDescriptor descriptor, PDCIDSystemInfo system) {
            refuse(name);
            return rest.getCIDFont(name, descriptor, system);
        }
    }

    /** 칸 자리의 어두운 점 수. */
    private static int ink(PDDocument doc, PDField field) throws IOException {
        BufferedImage page = new PDFRenderer(doc).renderImage(0);
        PDRectangle at = field.getWidgets().get(0).getRectangle();
        int dark = 0;
        for (int x = (int) at.getLowerLeftX() + 1; x < at.getUpperRightX() - 1; x++) {
            for (int y = (int) (page.getHeight() - at.getUpperRightY()) + 1; y < page.getHeight() - at.getLowerLeftY() - 1; y++) {
                if ((page.getRGB(x, y) & 0xff) < 128) dark++;
            }
        }
        return dark;
    }

    /** 글꼴이 Helvetica 뿐인 양식. {@code kept} 는 값만 있고 모양이 없다. */
    private static byte[] fieldForm(boolean needAppearances) throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            PDFont helvetica = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            try (PDPageContentStream out = new PDPageContentStream(doc, page)) {
                out.beginText();
                out.setFont(helvetica, 10);
                out.newLineAtOffset(60, 705);
                out.showText("Name");
                out.endText();
            }
            PDAcroForm form = new PDAcroForm(doc);
            doc.getDocumentCatalog().setAcroForm(form);
            PDResources resources = new PDResources();
            resources.put(COSName.getPDFName("Helv"), helvetica);
            form.setDefaultResources(resources);
            form.setDefaultAppearance("/Helv 10 Tf 0 g");
            form.setNeedAppearances(needAppearances);
            PDTextField code = text(form, "code");
            code.setMaxLen(4);
            PDTextField kept = text(form, "kept");
            kept.getCOSObject().setString(COSName.V, "old");
            PDComboBox unit = new PDComboBox(form);
            unit.setPartialName("unit");
            unit.setOptions(List.of("S", "M"), List.of("영업팀", "관리팀"));
            PDCheckBox agree = new PDCheckBox(form);
            agree.setPartialName("agree");
            List<PDField> fields = List.of(text(form, "name"), code, kept, unit, agree, text(form, "empty"));
            float top = 720;
            for (PDField f : fields) {
                PDAnnotationWidget w = f.getWidgets().get(0);
                w.setRectangle(new PDRectangle(120, top - 20, f == agree ? 14 : 150, f == agree ? 14 : 20));
                w.setPage(page);
                page.getAnnotations().add(w);
                top -= 40;
            }
            PDAppearanceDictionary look = new PDAppearanceDictionary();
            PDAppearanceEntry states = new PDAppearanceEntry(new COSDictionary());
            for (String state : List.of("Yes", "Off")) {
                PDAppearanceStream drawn = new PDAppearanceStream(doc);
                drawn.setBBox(new PDRectangle(14, 14));
                ((COSDictionary) states.getCOSObject()).setItem(COSName.getPDFName(state), drawn);
            }
            look.setNormalAppearance(states);
            agree.getWidgets().get(0).setAppearance(look);
            form.setFields(fields);
            return bytes(doc);
        }
    }

    private static PDTextField text(PDAcroForm form, String name) {
        PDTextField field = new PDTextField(form);
        field.setPartialName(name);
        return field;
    }

    /** 선으로 그린 표 — {@code >} 는 왼쪽 칸에 합쳐진 자리, {@code openSides} 는 맨 왼쪽·오른쪽 세로선이 없는 것. */
    private static byte[] ruled(String[][] cells, boolean openSides) throws IOException {
        float left = 60, top = 700, wide = 110, high = 24;
        int columns = cells[0].length;
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            PDType0Font font = PDType0Font.load(doc, PdfFormsTest.class.getResourceAsStream("/fonts/NanumGothic.ttf"));
            try (PDPageContentStream out = new PDPageContentStream(doc, page)) {
                for (int r = 0; r <= cells.length; r++) {
                    out.moveTo(left, top - r * high);
                    out.lineTo(left + columns * wide, top - r * high);
                    out.stroke();
                }
                for (int r = 0; r < cells.length; r++) {
                    for (int c = openSides ? 1 : 0; c <= columns - (openSides ? 1 : 0); c++) {
                        if (c < columns && cells[r][c].equals(">")) continue;
                        // 세로선은 얇게 칠한 네모로 — 한글이 내는 pdf 의 모양이다.
                        out.addRect(left + c * wide - 0.2f, top - (r + 1) * high, 0.4f, high);
                        out.fill();
                    }
                    for (int c = 0; c < columns; c++) {
                        if (cells[r][c].isEmpty() || cells[r][c].equals(">")) continue;
                        out.beginText();
                        out.setFont(font, 10);
                        out.newLineAtOffset(left + c * wide + 8, top - (r + 1) * high + 8);
                        out.showText(cells[r][c]);
                        out.endText();
                    }
                }
            }
            return bytes(doc);
        }
    }
}
