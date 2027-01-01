package com.daquv.quviagent.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm;
import org.apache.pdfbox.pdmodel.interactive.form.PDTextField;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.workspace.fileextract.ExtractResult;
import com.daquv.quviagent.workspace.fileextract.FileTextExtractor;
import com.daquv.quviagent.workspace.fileextract.HangulFixtures;
import com.daquv.quviagent.workspace.fileextract.PdfTextExtractor;

/**
 * Purpose: invariant — 올린 문서는 옆의 .md 로, 시트는 시트마다 .csv 로 뽑히고, csv 의 줄 번호는 시트의 행 번호, 칸 순서는 열
 *          순서다(빈 행·빈 칸도 자리를 지킨다). 뽑지 못한 원본은 사유와 함께 한 번만 알려지고 조용히 빈 글이 되지 않는다. 같은
 *          원본은 다시 뽑지 않고, 같은 이름으로 다시 올린 원본은 다시 뽑는다. 사람이 올린 파일이 뽑을 이름을 가졌으면 덮지 않고,
 *          agent 가 outputs/ 에 만든 파일은 뽑지 않는다.
 *          상한을 넘은 pdf 는 입력 칸이 있어도 사유와 함께 거절된다.
 *          10MB 를 넘는 xls 는 큰 문서와 같은 차례를 기다려 한 번에 하나만 펼친다.
 * Rule: SBX-I22, SBX-I11
 */
class WorkspaceExtractsTest {

    private static final String U = "u";
    private static final String S = "s-1";

    @TempDir
    Path root;

    private SessionWorkspaceService ws() {
        return SessionWorkspaceService.at(root, 10 * 1024 * 1024, 7);
    }

    private String read(String name) throws Exception {
        return Files.readString(root.resolve(U).resolve(S).resolve(name), StandardCharsets.UTF_8);
    }

    private boolean exists(String name) {
        return Files.exists(root.resolve(U).resolve(S).resolve(name));
    }

    @Test
    void eachSheetBecomesACsvWhoseLineIsTheRowAndWhoseFieldIsTheColumn() throws Exception {
        SessionWorkspaceService ws = ws();
        ws.put(U, S, "form.xlsx", workbook(new XSSFWorkbook()));

        assertThat(new WorkspaceExtracts(new FileTextExtractor()).sync(ws, U, S)).isEmpty();

        // 2행은 비었고, 3행의 B 칸도 비었다 — 줄과 칸이 자리를 지켜야 C3 가 셋째 줄 셋째 칸이다.
        assertThat(read("form.xlsx.RATE_TP.csv")).isEqualTo("code,label\n\n007,,\"고정, 금리\"\n");
        assertThat(read("form.xlsx.empty.csv")).isEmpty();
    }

    @Test
    void xlsSheetsAreExtractedTooAndFormulaCellsGiveTheirStoredResult() throws Exception {
        SessionWorkspaceService ws = ws();
        byte[] xls;
        try (HSSFWorkbook wb = new HSSFWorkbook()) {
            Sheet s = wb.createSheet("t");
            s.createRow(0).createCell(0).setCellValue("item");
            Row r = s.createRow(1);
            r.createCell(0).setCellValue(3);
            r.createCell(1).setCellFormula("A2*2");
            wb.getCreationHelper().createFormulaEvaluator().evaluateAll();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            wb.write(out);
            xls = out.toByteArray();
        }
        ws.put(U, S, "sum.xls", xls);

        new WorkspaceExtracts(new FileTextExtractor()).sync(ws, U, S);

        assertThat(read("sum.xls.t.csv")).isEqualTo("item\n3,6\n");
    }

    @Test
    void anXlsAboveTenMegabytesWaitsForTheLargeDocumentBeingRead() throws Exception {
        SessionWorkspaceService ws = SessionWorkspaceService.at(root, 20 * 1024 * 1024, 7);
        byte[] xls;
        try (HSSFWorkbook wb = new HSSFWorkbook()) {
            wb.createSheet("t").createRow(0).createCell(0).setCellValue("item");
            wb.addPicture(new byte[11 * 1024 * 1024], Workbook.PICTURE_TYPE_PNG);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            wb.write(out);
            xls = out.toByteArray();
        }
        ws.put(U, "s-doc", "big.docx", new byte[11 * 1024 * 1024]);
        ws.put(U, S, "big.xls", xls);
        CountDownLatch reading = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        WorkspaceExtracts extracts = new WorkspaceExtracts(new FileTextExtractor() {
            @Override
            public ExtractResult extract(String filename, byte[] content) {
                reading.countDown();
                try {
                    release.await();
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
                return ExtractResult.ok("docx", "the body of the large document", null);
            }
        });
        FutureTask<List<WorkspaceExtracts.Unreadable>> document = new FutureTask<>(() -> extracts.sync(ws, U, "s-doc"));
        FutureTask<List<WorkspaceExtracts.Unreadable>> sheet = new FutureTask<>(() -> extracts.sync(ws, U, S));
        Thread documentThread = new Thread(document);
        Thread sheetThread = new Thread(sheet);
        try {
            documentThread.start();
            assertThat(reading.await(30, TimeUnit.SECONDS)).isTrue();
            sheetThread.start();
            // 문서를 읽는 스레드가 쥔 자리를 기다리는 것까지 본다 — 끝나 버리면 기다리지 않은 것이다.
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
            boolean waits = false;
            while (!waits && !sheet.isDone() && System.nanoTime() < deadline) {
                ThreadInfo info = ManagementFactory.getThreadMXBean().getThreadInfo(sheetThread.getId());
                waits = info != null && info.getLockOwnerId() == documentThread.getId();
                Thread.sleep(5);
            }
            assertThat(waits).isTrue();
            assertThat(exists("big.xls.t.csv")).isFalse();
        } finally {
            release.countDown();
        }

        assertThat(document.get(30, TimeUnit.SECONDS)).isEmpty();
        assertThat(sheet.get(30, TimeUnit.SECONDS)).isEmpty();
        assertThat(read("big.xls.t.csv")).isEqualTo("item\n");
    }

    @Test
    void aDocumentBecomesTheMdBesideIt() throws Exception {
        SessionWorkspaceService ws = ws();
        ws.put(U, S, "memo.docx", docx("first version of the memo body"));

        new WorkspaceExtracts(new FileTextExtractor()).sync(ws, U, S);

        assertThat(read("memo.docx.md")).contains("first version of the memo body");
    }

    @Test
    void aHangulDocumentToo() throws Exception {
        SessionWorkspaceService ws = ws();
        ws.put(U, S, "보고.hwpx", HangulFixtures.hwpxReport());

        assertThat(new WorkspaceExtracts(new FileTextExtractor()).sync(ws, U, S)).isEmpty();

        assertThat(read("보고.hwpx.md")).contains("| 구분 | 2026년 |");
    }

    @Test
    void aFileThatCannotBeExtractedIsNamedOnceWithItsReason() throws Exception {
        SessionWorkspaceService ws = ws();
        ws.put(U, S, "report.hwpx", new byte[] {1, 2, 3});
        WorkspaceExtracts extracts = new WorkspaceExtracts(new FileTextExtractor());

        assertThat(extracts.sync(ws, U, S)).singleElement().satisfies(u -> {
            assertThat(u.name()).isEqualTo("report.hwpx");
            assertThat(u.reason()).contains("could not be read");
        });
        assertThat(extracts.sync(ws, U, S)).isEmpty();
        assertThat(exists("report.hwpx.md")).isFalse();
    }

    @Test
    void aPdfPastAReadCapIsRefusedWithItsReason_evenWithAFormField() throws Exception {
        SessionWorkspaceService ws = ws();
        ws.put(U, S, "long.pdf", pdfWithField(5_001));
        ws.put(U, S, "dense.pdf", pdfWithField(0, "the first page is an ordinary one", "a".repeat(PdfTextExtractor.MAX_PAGE_CHARS + 1)));

        assertThat(new WorkspaceExtracts(new FileTextExtractor()).sync(ws, U, S))
                .anySatisfy(u -> {
                    assertThat(u.name()).isEqualTo("long.pdf");
                    assertThat(u.reason()).contains("page read limit");
                })
                .anySatisfy(u -> {
                    assertThat(u.name()).isEqualTo("dense.pdf");
                    assertThat(u.reason()).contains("pdf page 2");
                })
                .hasSize(2);
        assertThat(exists("long.pdf.md")).isFalse();
        assertThat(exists("dense.pdf.md")).isFalse();
    }

    @Test
    void aPdfWithoutATextLayerGivesItsFormFieldsAlone() throws Exception {
        SessionWorkspaceService ws = ws();
        ws.put(U, S, "scan.pdf", pdfWithField(1));

        assertThat(new WorkspaceExtracts(new FileTextExtractor()).sync(ws, U, S)).isEmpty();

        assertThat(read("scan.pdf.md")).startsWith("## Form fields").contains("| applicant | text |");
    }

    // property: 같은 원본은 한 번만 푼다 — 셸을 부를 때마다 문서 전체를 다시 파싱하지 않는다.
    @Test
    void theSameUploadIsExtractedOnce_andAReplacedOneAgain() throws Exception {
        AtomicInteger runs = new AtomicInteger();
        WorkspaceExtracts extracts = new WorkspaceExtracts(new FileTextExtractor() {
            @Override
            public ExtractResult extract(String filename, byte[] content) {
                runs.incrementAndGet();
                return super.extract(filename, content);
            }
        });
        SessionWorkspaceService ws = ws();
        ws.put(U, S, "memo.docx", docx("first version"));

        extracts.sync(ws, U, S);
        extracts.sync(ws, U, S);
        assertThat(runs).hasValue(1);

        Path original = root.resolve(U).resolve(S).resolve("memo.docx");
        Files.write(original, docx("second version, longer"));
        Files.setLastModifiedTime(original, FileTime.fromMillis(Files.getLastModifiedTime(original).toMillis() + 1_000));
        extracts.sync(ws, U, S);

        assertThat(runs).hasValue(2);
        assertThat(read("memo.docx.md")).contains("second version").doesNotContain("first version");
    }

    @Test
    void anUploadHoldingTheExtractsNameIsNeverOverwritten() throws Exception {
        SessionWorkspaceService ws = ws();
        ws.put(U, S, "memo.docx.md", "the person's own notes".getBytes(StandardCharsets.UTF_8));
        ws.put(U, S, "memo.docx", docx("document body"));

        new WorkspaceExtracts(new FileTextExtractor()).sync(ws, U, S);

        assertThat(read("memo.docx.md")).isEqualTo("the person's own notes");
    }

    @Test
    void filesTheAgentMadeAreNotExtracted() throws Exception {
        SessionWorkspaceService ws = ws();
        ws.write(U, S, "out.docx", docx("made by the agent"));

        assertThat(new WorkspaceExtracts(new FileTextExtractor()).sync(ws, U, S)).isEmpty();

        assertThat(exists("outputs/out.docx.md")).isFalse();
    }

    @Test
    void theRecordFileStaysOutOfTheListing() throws Exception {
        SessionWorkspaceService ws = ws();
        ws.put(U, S, "memo.docx", docx("the body of a memo that is long enough to count as text"));

        new WorkspaceExtracts(new FileTextExtractor()).sync(ws, U, S);

        assertThat(ws.list(U, S)).extracting(SessionWorkspaceService.Entry::name)
                .containsExactly("memo.docx", "memo.docx.md");
    }

    private static byte[] workbook(Workbook wb) throws Exception {
        try (wb) {
            Sheet s = wb.createSheet("RATE_TP");
            Row h = s.createRow(0);
            h.createCell(0).setCellValue("code");
            h.createCell(1).setCellValue("label");
            Row r = s.createRow(2);
            r.createCell(0).setCellValue("007");
            r.createCell(2).setCellValue("고정, 금리");
            wb.createSheet("empty");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            wb.write(out);
            return out.toByteArray();
        }
    }

    /** 빈 쪽 {@code blankPages} 장 뒤에 글마다 한 쪽. 입력 칸은 하나다. */
    private static byte[] pdfWithField(int blankPages, String... pages) throws Exception {
        try (PDDocument document = new PDDocument()) {
            for (int i = 0; i < blankPages; i++) {
                document.addPage(new PDPage());
            }
            for (String text : pages) {
                PDPage page = new PDPage();
                document.addPage(page);
                try (PDPageContentStream out = new PDPageContentStream(document, page)) {
                    out.beginText();
                    out.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 10);
                    out.newLineAtOffset(50, 700);
                    out.showText(text);
                    out.endText();
                }
            }
            PDAcroForm form = new PDAcroForm(document);
            document.getDocumentCatalog().setAcroForm(form);
            PDTextField field = new PDTextField(form);
            field.setPartialName("applicant");
            field.getWidgets().get(0).setPage(document.getPage(0));
            document.getPage(0).getAnnotations().add(field.getWidgets().get(0));
            form.setFields(List.of(field));
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        }
    }

    private static byte[] docx(String body) throws Exception {
        try (XWPFDocument document = new XWPFDocument()) {
            document.createParagraph().createRun().setText(body);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.write(out);
            return out.toByteArray();
        }
    }
}
