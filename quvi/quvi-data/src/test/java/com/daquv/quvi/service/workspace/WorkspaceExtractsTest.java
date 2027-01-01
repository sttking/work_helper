package com.daquv.quvi.service.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.concurrent.atomic.AtomicInteger;

import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quvi.fileextract.ExtractResult;
import com.daquv.quvi.fileextract.FileTextExtractor;

/**
 * Purpose: invariant — 올린 문서는 옆의 .md 로, 시트는 시트마다 .csv 로 뽑히고, csv 의 줄 번호는 시트의 행 번호, 칸 순서는 열
 *          순서다(빈 행·빈 칸도 자리를 지킨다). 뽑지 못한 원본은 사유와 함께 한 번만 알려지고 조용히 빈 글이 되지 않는다. 같은
 *          원본은 다시 뽑지 않고, 같은 이름으로 다시 올린 원본은 다시 뽑는다. 사람이 올린 파일이 뽑을 이름을 가졌으면 덮지 않고,
 *          agent 가 outputs/ 에 만든 파일은 뽑지 않는다.
 *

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
    void aDocumentBecomesTheMdBesideIt() throws Exception {
        SessionWorkspaceService ws = ws();
        ws.put(U, S, "memo.docx", docx("first version of the memo body"));

        new WorkspaceExtracts(new FileTextExtractor()).sync(ws, U, S);

        assertThat(read("memo.docx.md")).contains("first version of the memo body");
    }

    @Test
    void aFileThatCannotBeExtractedIsNamedOnceWithItsReason() throws Exception {
        SessionWorkspaceService ws = ws();
        ws.put(U, S, "report.hwpx", new byte[] {1, 2, 3});
        WorkspaceExtracts extracts = new WorkspaceExtracts(new FileTextExtractor());

        assertThat(extracts.sync(ws, U, S)).singleElement().satisfies(u -> {
            assertThat(u.name()).isEqualTo("report.hwpx");
            assertThat(u.reason()).contains("hwpx");
        });
        assertThat(extracts.sync(ws, U, S)).isEmpty();
        assertThat(exists("report.hwpx.md")).isFalse();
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

    private static byte[] docx(String body) throws Exception {
        try (XWPFDocument document = new XWPFDocument()) {
            document.createParagraph().createRun().setText(body);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.write(out);
            return out.toByteArray();
        }
    }
}
