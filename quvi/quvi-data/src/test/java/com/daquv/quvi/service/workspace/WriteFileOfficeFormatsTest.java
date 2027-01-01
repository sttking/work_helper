package com.daquv.quvi.service.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Font;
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

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.common.tool.workspace.WriteFileHandler;
import com.daquv.quvi.agent.common.tool.workspace.WriteFileArgs;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — WriteFile 이 만든 docx·pptx 와 양식 채우기의 결과는 실제로 열리는 파일이고 agent 가 넘긴 내용을 든다.
 *          양식을 채워도 원본은 그대로이고 서식·수식은 남으며, 못 찾은 글과 덮어쓴 수식은 조용히 넘기지 않고 보고한다.
 *          확장자가 받지 않는 인자 묶음은 그 확장자가 받는 묶음을 알려 주며 거절한다.
 */
class WriteFileOfficeFormatsTest {

    private static final String USER = "u";
    private static final String SESSION = "s-1";

    @TempDir
    Path root;

    private final ObjectMapper json = new ObjectMapper();

    private SessionWorkspaceService ws() {
        return SessionWorkspaceService.at(root, 4 * 1024 * 1024, 7);
    }

    private static AgentState state() {
        AgentState s = new AgentState();
        s.setUserId(USER);
        s.setSessionId(SESSION);
        return s;
    }

    private Map<?, ?> call(SessionWorkspaceService ws, Map<String, Object> args) throws Exception {
        return json.readValue(new WriteFileHandler<AgentState>(ws).execute(state(), "WriteFile", args), Map.class);
    }

    private Path out(String name) {
        return root.resolve(USER).resolve(SESSION).resolve("outputs").resolve(name);
    }

    @Test
    void aDocxOpensAndCarriesItsBlocks() throws Exception {
        SessionWorkspaceService ws = ws();

        Map<?, ?> r = call(ws, Map.of("name", "report.docx", "blocks", List.of(
                Map.of("kind", "heading", "level", 1, "text", "Monthly report"),
                Map.of("kind", "paragraph", "text", "Sales rose."),
                Map.of("kind", "bullets", "items", List.of("East", "West")),
                Map.of("kind", "table", "columns", List.of("region", "amount"),
                        "rows", List.of(List.of("East", 10), List.of("West", 20))))));

        assertThat(r.get("success")).isEqualTo(true);
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(Files.readAllBytes(out("report.docx"))))) {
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
        SessionWorkspaceService ws = ws();

        Map<?, ?> r = call(ws, Map.of("name", "deck.pptx", "slides", List.of(
                Map.of("title", "Overview", "bullets", List.of("one", "two")),
                Map.of("title", "Numbers", "columns", List.of("region", "amount"),
                        "rows", List.of(List.of("East", 10)), "notes", "say this aloud"))));

        assertThat(r.get("success")).isEqualTo(true);
        try (XMLSlideShow ppt = new XMLSlideShow(new ByteArrayInputStream(Files.readAllBytes(out("deck.pptx"))))) {
            assertThat(ppt.getSlides()).hasSize(2);
            assertThat(String.join("|", textOf(ppt.getSlides().get(0)))).contains("Overview", "one", "two");
            XSLFTable table = ppt.getSlides().get(1).getShapes().stream()
                    .filter(XSLFTable.class::isInstance).map(XSLFTable.class::cast).findFirst().orElseThrow();
            assertThat(table.getCell(1, 0).getText()).isEqualTo("East");
            assertThat(table.getCell(1, 1).getText()).isEqualTo("10");
            List<String> notes = new ArrayList<>();
            for (XSLFTextShape placeholder : ppt.getSlides().get(1).getNotes().getPlaceholders()) {
                notes.add(placeholder.getText());
            }
            assertThat(notes).anyMatch(t -> t.contains("say this aloud"));
        }
    }

    @Test
    void aWorkbookTemplateIsFilledWithoutTouchingTheOriginal_keepingStyleAndFormulas() throws Exception {
        SessionWorkspaceService ws = ws();
        byte[] template = workbookTemplate();
        ws.put(USER, SESSION, "form.xlsx", template);

        Map<?, ?> r = call(ws, Map.of("name", "filled.xlsx", "template", "form.xlsx", "cells", List.of(
                Map.of("sheet", "S", "ref", "B2", "value", 5),
                Map.of("sheet", "S", "ref", "B3", "value", 7),
                Map.of("sheet", "S", "ref", "D1", "value", "memo"),
                Map.of("sheet", "S", "ref", "C1", "value", 99))));

        assertThat(r.get("success")).isEqualTo(true);
        assertThat(Files.readAllBytes(root.resolve(USER).resolve(SESSION).resolve("form.xlsx")))
                .as("원본은 그대로다").isEqualTo(template);
        assertThat(strings(((Map<?, ?>) r.get("data")).get("overwroteFormulas"))).containsExactly("S!C1");
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(Files.readAllBytes(out("filled.xlsx"))))) {
            XSSFSheet s = wb.getSheet("S");
            assertThat(s.getRow(1).getCell(1).getNumericCellValue()).isEqualTo(5.0);
            assertThat(s.getRow(0).getCell(3).getStringCellValue()).isEqualTo("memo");
            assertThat(s.getRow(0).getCell(1).getCellStyle().getFont().getBold()).as("머리 칸의 서식이 남는다").isTrue();
            assertThat(s.getRow(0).getCell(2).getNumericCellValue()).isEqualTo(99.0);
            assertThat(s.getRow(3).getCell(1).getCellType()).as("건드리지 않은 수식은 수식이다").isEqualTo(CellType.FORMULA);
        }
    }

    @Test
    void aDocxTemplateReplacesTextSplitAcrossRunsAndInTables_andReportsWhatItDidNotFind() throws Exception {
        SessionWorkspaceService ws = ws();
        ws.put(USER, SESSION, "letter.docx", docxTemplate());

        Map<?, ?> r = call(ws, Map.of("name", "letter-kim.docx", "template", "letter.docx", "replacements", List.of(
                Map.of("find", "{{name}}", "replace", "Kim"),
                Map.of("find", "{{amount}}", "replace", "1,200"),
                Map.of("find", "{{missing}}", "replace", "x"))));

        assertThat(r.get("success")).isEqualTo(true);
        Map<?, ?> data = (Map<?, ?>) r.get("data");
        assertThat(strings(data.get("notFound"))).containsExactly("{{missing}}");
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(Files.readAllBytes(out("letter-kim.docx"))))) {
            assertThat(doc.getParagraphs().get(0).getText()).isEqualTo("Dear Kim, thanks");
            assertThat(doc.getTables().get(0).getRow(0).getCell(0).getText()).isEqualTo("1,200");
        }
    }

    @Test
    void aFindSplitAcrossRunsIsReplacedEvenWhenTheReplacementContainsIt_andNotReportedAsMissing() throws Exception {
        SessionWorkspaceService ws = ws();
        ws.put(USER, SESSION, "plan.docx", docxWithRuns("20", "25 plan"));

        Map<?, ?> r = call(ws, Map.of("name", "plan-fy.docx", "template", "plan.docx", "replacements", List.of(
                Map.of("find", "2025", "replace", "FY2025"))));

        assertThat(r.get("success")).isEqualTo(true);
        Map<?, ?> data = (Map<?, ?>) r.get("data");
        assertThat(data.get("notFound")).isNull();
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(Files.readAllBytes(out("plan-fy.docx"))))) {
            assertThat(doc.getParagraphs().get(0).getText()).isEqualTo("FY2025 plan");
        }
    }

    @Test
    void eachOccurrenceInTheTemplateIsReplacedOnce_andTextOutsideItStaysInItsOwnRun() {
        String[] runs = {"Dear {{na", "me}}, xaa", "a"};
        int replacedName = WorkspaceTemplateFiller.replaceInRuns(runs.length, k -> runs[k], (k, t) -> runs[k] = t,
                new WriteFileArgs.Replacement("{{name}}", "Kim"));
        int replacedAa = WorkspaceTemplateFiller.replaceInRuns(runs.length, k -> runs[k], (k, t) -> runs[k] = t,
                new WriteFileArgs.Replacement("aa", "a"));

        assertThat(replacedName).isEqualTo(1);
        assertThat(replacedAa).isEqualTo(1);
        assertThat(runs).containsExactly("Dear Kim", ", xa", "a");
    }

    @Test
    void aPptxTemplateReplacesText() throws Exception {
        SessionWorkspaceService ws = ws();
        ws.put(USER, SESSION, "tmpl.pptx", pptxTemplate());

        Map<?, ?> r = call(ws, Map.of("name", "out.pptx", "template", "tmpl.pptx", "replacements", List.of(
                Map.of("find", "{{total}}", "replace", "42"))));

        assertThat(r.get("success")).isEqualTo(true);
        try (XMLSlideShow ppt = new XMLSlideShow(new ByteArrayInputStream(Files.readAllBytes(out("out.pptx"))))) {
            assertThat(String.join("|", textOf(ppt.getSlides().get(0)))).contains("Total: 42");
        }
    }

    @Test
    void anArgumentGroupThatDoesNotBelongToTheExtensionIsRefusedWithTheRightOne() throws Exception {
        SessionWorkspaceService ws = ws();

        Map<?, ?> r = call(ws, Map.of("name", "a.docx", "sheets", List.of(Map.of("rows", List.of()))));

        assertThat(r.get("success")).isEqualTo(false);
        assertThat(String.valueOf(r)).contains("takes blocks").contains("sheets");
        assertThat(ws.list(USER, SESSION)).isEmpty();
    }

    @Test
    void aTemplateMustExistAndKeepItsFormat() throws Exception {
        SessionWorkspaceService ws = ws();
        ws.put(USER, SESSION, "form.xlsx", workbookTemplate());

        Map<?, ?> missing = call(ws, Map.of("name", "a.xlsx", "template", "nope.xlsx", "cells", List.of(
                Map.of("sheet", "S", "ref", "A1", "value", "x"))));
        Map<?, ?> otherFormat = call(ws, Map.of("name", "a.docx", "template", "form.xlsx", "replacements", List.of(
                Map.of("find", "a", "replace", "b"))));

        assertThat(missing.get("success")).isEqualTo(false);
        assertThat(String.valueOf(missing)).contains("not in the workspace");
        assertThat(otherFormat.get("success")).isEqualTo(false);
        assertThat(String.valueOf(otherFormat)).contains(".xlsx");
    }

    @Test
    void aResentUploadIsKeptOnce_butChangedContentIsAnotherFile() throws Exception {
        SessionWorkspaceService ws = ws();
        byte[] v1 = "a,b\n1,2\n".getBytes(StandardCharsets.UTF_8);

        ws.putIfNew(USER, SESSION, "data.csv", v1);
        ws.putIfNew(USER, SESSION, "data.csv", v1);
        ws.putIfNew(USER, SESSION, "data.csv", "a,b\n3,4\n".getBytes(StandardCharsets.UTF_8));
        ws.putIfNew(USER, SESSION, "data.csv", v1);

        assertThat(ws.list(USER, SESSION)).extracting(SessionWorkspaceService.Entry::name)
                .containsExactly("data (2).csv", "data.csv");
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
