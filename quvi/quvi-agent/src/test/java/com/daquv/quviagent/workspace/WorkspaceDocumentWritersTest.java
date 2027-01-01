package com.daquv.quviagent.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFShape;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTable;
import org.apache.poi.xslf.usermodel.XSLFTextBox;
import org.apache.poi.xslf.usermodel.XSLFTextShape;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.workspace.WriteFileArgs.Block;
import com.daquv.quviagent.workspace.WriteFileArgs.Cell;
import com.daquv.quviagent.workspace.WriteFileArgs.Replacement;
import com.daquv.quviagent.workspace.WriteFileArgs.Slide;

/**
 * Purpose: invariant — the docx, pptx and filled templates the writers make are files that really open and carry what they
 *          were given. Filling a template leaves the original bytes alone and keeps its style and formulas; a find that
 *          is missing and a formula that was overwritten are reported, not passed over silently.
 *          (Ported from the WriteFile tool test: this module has the writers, not the tool.)
 */
class WorkspaceDocumentWritersTest {

    @Test
    void aDocxOpensAndCarriesItsBlocks() throws Exception {
        byte[] bytes = WorkspaceDocxWriter.write(List.of(
                new Block("heading", 1, "Monthly report", null, null, null),
                new Block("paragraph", null, "Sales rose.", null, null, null),
                new Block("bullets", null, null, List.of("East", "West"), null, null),
                new Block("table", null, null, null, List.of("region", "amount"),
                        List.of(List.<Object>of("East", 10), List.<Object>of("West", 20)))));

        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(bytes))) {
            assertThat(doc.getParagraphs()).extracting(XWPFParagraph::getText)
                    .contains("Monthly report", "Sales rose.", "• East", "• West");
            XWPFTable table = doc.getTables().get(0);
            assertThat(table.getRow(0).getCell(1).getText()).isEqualTo("amount");
            assertThat(table.getRow(2).getCell(0).getText()).isEqualTo("West");
            assertThat(table.getRow(2).getCell(1).getText()).isEqualTo("20");
        }
    }

    @Test
    void aPptxOpensAndCarriesItsSlides() throws Exception {
        byte[] bytes = WorkspacePptxWriter.write(List.of(
                new Slide("Overview", List.of("one", "two"), null, null, null),
                new Slide("Numbers", null, List.of("region", "amount"), List.of(List.<Object>of("East", 10)),
                        "say this aloud")));

        try (XMLSlideShow ppt = new XMLSlideShow(new ByteArrayInputStream(bytes))) {
            assertThat(ppt.getSlides()).hasSize(2);
            assertThat(String.join("|", textOf(ppt.getSlides().get(0)))).contains("Overview", "one", "two");
            XSLFTable table = ppt.getSlides().get(1).getShapes().stream()
                    .filter(XSLFTable.class::isInstance).map(XSLFTable.class::cast).findFirst().orElseThrow();
            assertThat(table.getCell(1, 0).getText()).isEqualTo("East");
            assertThat(table.getCell(1, 1).getText()).isEqualTo("10");
            List<String> notes = new ArrayList<>();
            for (var placeholder : ppt.getSlides().get(1).getNotes().getPlaceholders()) {
                notes.add(placeholder.getText());
            }
            assertThat(notes).anyMatch(t -> t.contains("say this aloud"));
        }
    }

    @Test
    void aWorkbookTemplateIsFilledWithoutTouchingTheOriginal_keepingStyleAndFormulas() throws Exception {
        byte[] template = workbookTemplate();
        byte[] before = template.clone();

        WorkspaceTemplateFiller.Result r = WorkspaceTemplateFiller.fillWorkbook(template, List.of(
                new Cell("S", "B2", 5), new Cell("S", "B3", 7), new Cell("S", "D1", "memo"), new Cell("S", "C1", 99)));

        assertThat(template).as("원본은 그대로다").isEqualTo(before);
        assertThat(strings(r.report().get("overwroteFormulas"))).containsExactly("S!C1");
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(r.bytes()))) {
            XSSFSheet s = wb.getSheet("S");
            assertThat(s.getRow(1).getCell(1).getNumericCellValue()).isEqualTo(5.0);
            assertThat(s.getRow(0).getCell(3).getStringCellValue()).isEqualTo("memo");
            assertThat(s.getRow(0).getCell(1).getCellStyle().getFont().getBold()).as("머리 칸의 서식이 남는다").isTrue();
            assertThat(s.getRow(0).getCell(2).getCellType()).as("값으로 덮은 수식은 남지 않는다").isEqualTo(CellType.NUMERIC);
            assertThat(s.getRow(0).getCell(2).getNumericCellValue()).isEqualTo(99.0);
            assertThat(s.getRow(3).getCell(1).getCellType()).as("건드리지 않은 수식은 수식이다").isEqualTo(CellType.FORMULA);
        }
    }

    @Test
    void aFilledWorkbookNeverShowsTheResultsItsFormulasHadBefore(@TempDir Path dir) throws Exception {
        ByteArrayOutputStream template = new ByteArrayOutputStream();
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            XSSFSheet s = wb.createSheet("S");
            s.createRow(0).createCell(0).setCellValue(100);
            s.getRow(0).createCell(1).setCellFormula("SUM(A1:A1)");
            s.getRow(0).createCell(2).setCellFormula("IF(A1>200,\"over\",\"under\")");
            wb.getCreationHelper().createFormulaEvaluator().evaluateAll();
            wb.write(template);
        }

        WorkspaceTemplateFiller.Result r = WorkspaceTemplateFiller.fillWorkbook(template.toByteArray(),
                List.of(new Cell("S", "A1", 250)));

        List<FilePreview.Cell> shown = SheetPreviews.xlsx(Files.write(dir.resolve("filled.xlsx"), r.bytes()))
                .sheets().get(0).rows().get(0).cells();
        assertThat(shown).extracting(FilePreview.Cell::text)
                .containsExactly("250", "=SUM(A1:A1)", "=IF(A1>200,\"over\",\"under\")");
        assertThat(String.valueOf(r.report().get("formulas"))).startsWith("2 formula cells");
    }

    @Test
    void aCellInsideAnArrayFormulaIsRefusedByName() throws Exception {
        ByteArrayOutputStream template = new ByteArrayOutputStream();
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            wb.createSheet("S").setArrayFormula("A1:A2*2", CellRangeAddress.valueOf("B1:B2"));
            wb.write(template);
        }

        assertThatThrownBy(() -> WorkspaceTemplateFiller.fillWorkbook(template.toByteArray(), List.of(new Cell("S", "B2", 1))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("S!B2").hasMessageContaining("B1:B2");
    }

    @Test
    void aDocxTemplateReplacesTextSplitAcrossRunsAndInTables_andReportsWhatItDidNotFind() throws Exception {
        WorkspaceTemplateFiller.Result r = WorkspaceTemplateFiller.fillDocx(docxTemplate(), List.of(
                new Replacement("{{name}}", "Kim"), new Replacement("{{amount}}", "1,200"),
                new Replacement("{{missing}}", "x")));

        assertThat(strings(r.report().get("notFound"))).containsExactly("{{missing}}");
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(r.bytes()))) {
            assertThat(doc.getParagraphs().get(0).getText()).isEqualTo("Dear Kim, thanks");
            assertThat(doc.getTables().get(0).getRow(0).getCell(0).getText()).isEqualTo("1,200");
        }
    }

    @Test
    void aFindSplitAcrossRunsIsReplacedEvenWhenTheReplacementContainsIt_andNotReportedAsMissing() throws Exception {
        WorkspaceTemplateFiller.Result r = WorkspaceTemplateFiller.fillDocx(docxWithRuns("20", "25 plan"),
                List.of(new Replacement("2025", "FY2025")));

        assertThat(r.report().get("notFound")).isNull();
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(r.bytes()))) {
            assertThat(doc.getParagraphs().get(0).getText()).isEqualTo("FY2025 plan");
        }
    }

    @Test
    void eachOccurrenceInTheTemplateIsReplacedOnce_andTextOutsideItStaysInItsOwnRun() {
        String[] runs = {"Dear {{na", "me}}, xaa", "a"};
        int replacedName = WorkspaceTemplateFiller.replaceInRuns(runs.length, k -> runs[k], (k, t) -> runs[k] = t,
                new Replacement("{{name}}", "Kim"));
        int replacedAa = WorkspaceTemplateFiller.replaceInRuns(runs.length, k -> runs[k], (k, t) -> runs[k] = t,
                new Replacement("aa", "a"));

        assertThat(replacedName).isEqualTo(1);
        assertThat(replacedAa).isEqualTo(1);
        assertThat(runs).containsExactly("Dear Kim", ", xa", "a");
    }

    @Test
    void aPptxTemplateReplacesText() throws Exception {
        WorkspaceTemplateFiller.Result r = WorkspaceTemplateFiller.fillPptx(pptxTemplate(),
                List.of(new Replacement("{{total}}", "42")));

        try (XMLSlideShow ppt = new XMLSlideShow(new ByteArrayInputStream(r.bytes()))) {
            assertThat(String.join("|", textOf(ppt.getSlides().get(0)))).contains("Total: 42");
        }
    }

    @Test
    void aTemplateFillWithNothingToDoIsRefused() throws Exception {
        assertThatThrownBy(() -> WorkspaceTemplateFiller.fillWorkbook(workbookTemplate(), List.of()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("cells");
        assertThatThrownBy(() -> WorkspaceDocxWriter.write(List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static List<String> strings(Object list) {
        List<String> out = new ArrayList<>();
        for (Object o : (List<?>) list) {
            out.add(String.valueOf(o));
        }
        return out;
    }

    private static List<String> textOf(XSLFSlide slide) {
        List<String> out = new ArrayList<>();
        for (XSLFShape s : slide.getShapes()) {
            if (s instanceof XSLFTextShape t) {
                out.add(t.getText());
            }
        }
        return out;
    }

    private static byte[] workbookTemplate() throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            XSSFSheet s = wb.createSheet("S");
            Font bold = wb.createFont();
            bold.setBold(true);
            CellStyle head = wb.createCellStyle();
            head.setFont(bold);
            s.createRow(0).createCell(0).setCellValue("name");
            s.getRow(0).createCell(1).setCellValue("amount");
            s.getRow(0).getCell(1).setCellStyle(head);
            s.getRow(0).createCell(2).setCellFormula("SUM(B2:B3)");
            s.createRow(1).createCell(0).setCellValue("east");
            s.createRow(2).createCell(0).setCellValue("west");
            s.createRow(3).createCell(1).setCellFormula("SUM(B2:B3)");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            wb.write(out);
            return out.toByteArray();
        }
    }

    private static byte[] docxTemplate() throws Exception {
        try (XWPFDocument doc = new XWPFDocument()) {
            XWPFParagraph p = doc.createParagraph();
            p.createRun().setText("Dear {{na");
            p.createRun().setText("me}}, thanks");
            XWPFTable table = doc.createTable(1, 1);
            table.getRow(0).getCell(0).setText("{{amount}}");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.write(out);
            return out.toByteArray();
        }
    }

    private static byte[] docxWithRuns(String... runs) throws Exception {
        try (XWPFDocument doc = new XWPFDocument()) {
            XWPFParagraph p = doc.createParagraph();
            for (String run : runs) {
                p.createRun().setText(run);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.write(out);
            return out.toByteArray();
        }
    }

    private static byte[] pptxTemplate() throws Exception {
        try (XMLSlideShow ppt = new XMLSlideShow()) {
            XSLFSlide slide = ppt.createSlide();
            XSLFTextBox box = slide.createTextBox();
            box.setAnchor(new java.awt.geom.Rectangle2D.Double(10, 10, 300, 50));
            box.setText("Total: {{total}}");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ppt.write(out);
            return out.toByteArray();
        }
    }
}
