package com.daquv.quvi.fileextract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quvi.agent.common.tool.workspace.WriteFileArgs;
import com.daquv.quvi.service.workspace.WorkspaceTemplateFiller;
import com.daquv.quvi.service.workspace.XlsxSheets;

/**
 * Purpose: invariant — 사용자가 올린 파일을 파싱하는 경로의 하드닝을 잠근다. 외부 엔티티 차단이
 * "파서가 의존성 트리에 없어서" 성립하던 시절이 있었고, 그건 계약이 아니라 우연이었다.
 * 여기서 잠그는 주장 둘:
 *
 * <ul>
 *   <li>업로드 문서 하나로 컨테이너의 로컬 파일이 추출 텍스트에 실려 나가지 않는다.</li>
 *   <li>압축된 10MB 가 풀리면서 힙을 통째로 먹지 않는다 — 업로드 게이트는 압축된 크기만 본다.</li>
 * </ul>
 *
 */
@DisplayName("문서 파싱 하드닝")
class FileHardeningTest {

    private static final String SECRET = "TOP-SECRET-CANARY-VALUE";
    private static final String MARKER = "XXE-MARKER";

    private final FileTextExtractor extractor = new FileTextExtractor();

    @Test
    @DisplayName("docx 의 외부 엔티티는 로컬 파일을 추출 텍스트로 실어 나르지 못한다")
    void docxCannotExfiltrateLocalFileViaExternalEntity(@TempDir Path tmp) throws Exception {
        Path secretFile = Files.writeString(tmp.resolve("secret.txt"), SECRET);
        byte[] malicious = RawDocx.withDocumentXml("""
                <?xml version="1.0" encoding="UTF-8"?>
                <!DOCTYPE w:document [ <!ENTITY xxe SYSTEM "file://%s"> ]>
                <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                  <w:body><w:p><w:r><w:t>&xxe;</w:t></w:r></w:p></w:body>
                </w:document>
                """.formatted(secretFile.toAbsolutePath()));

        Throwable thrown = catchThrowable(() -> {
            ExtractResult result = extractor.extract("evil.docx", malicious);
            assertThat(result.text()).doesNotContain(SECRET);
        });

        // 거절이든 빈 추출이든 상관없다 — 잠그는 것은 "비밀이 밖으로 안 나온다" 하나다.
        if (thrown != null) {
            assertThat(thrown).isInstanceOf(FileTextExtractException.class);
            assertThat(stringify(thrown)).doesNotContain(SECRET);
        }
    }

    // xlsx 의 shared strings 와 pptx 의 모든 part 는 SafeXml 이 아니라 POI 자기 파서가 읽는다.
    // 그 파서의 기본값이 바뀌어도 아래 두 테스트가 신호를 낸다.
    @Test
    @DisplayName("xlsx shared strings 의 외부 엔티티는 로컬 파일을 셀 값으로 실어 나르지 못한다")
    void xlsxSharedStringsCannotExfiltrateLocalFileViaExternalEntity(@TempDir Path tmp) throws Exception {
        Path secretFile = Files.writeString(tmp.resolve("secret.txt"), SECRET);
        byte[] clean;
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            wb.createSheet("s").createRow(0).createCell(0).setCellValue(MARKER);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            wb.write(out);
            clean = out.toByteArray();
        }
        byte[] malicious = withExternalEntity(clean, "xl/sharedStrings.xml", secretFile);
        Path xlsx = Files.write(tmp.resolve("evil.xlsx"), malicious);

        List<String> cells = new ArrayList<>();
        Throwable thrown = catchThrowable(() -> XlsxSheets.forEachSheet(xlsx,
                (name, feed) -> feed.forEachRow(values -> cells.addAll(values))));

        assertThat(cells).noneMatch(v -> v.contains(SECRET));
        if (thrown != null) {
            assertThat(stringify(thrown)).doesNotContain(SECRET);
        }
    }

    @Test
    @DisplayName("pptx 슬라이드·발표자 노트의 외부 엔티티는 로컬 파일을 추출 텍스트로 실어 나르지 못한다")
    void pptxCannotExfiltrateLocalFileViaExternalEntity(@TempDir Path tmp) throws Exception {
        Path secretFile = Files.writeString(tmp.resolve("secret.txt"), SECRET);
        byte[] clean = FileFixtures.pptx(MARKER, "cell", MARKER, "grouped");

        for (String part : List.of("ppt/slides/slide1.xml", "ppt/notesSlides/notesSlide1.xml")) {
            byte[] malicious = withExternalEntity(clean, part, secretFile);

            Throwable thrown = catchThrowable(() -> {
                ExtractResult result = extractor.extract("evil.pptx", malicious);
                assertThat(result.text()).as(part).doesNotContain(SECRET);
            });

            if (thrown != null) {
                assertThat(thrown).as(part).isInstanceOf(FileTextExtractException.class);
                assertThat(stringify(thrown)).as(part).doesNotContain(SECRET);
            }
        }
    }

    @Test
    @DisplayName("SafeXml 로 만든 SAX 파서는 DOCTYPE 자체를 거절한다")
    void safeXmlRejectsDoctype() throws Exception {
        String withDoctype = """
                <?xml version="1.0"?>
                <!DOCTYPE root [ <!ENTITY e "x"> ]>
                <root>&e;</root>
                """;

        assertThatThrownBy(() -> SafeXml.saxParserFactory().newSAXParser()
                .parse(new ByteArrayInputStream(withDoctype.getBytes(StandardCharsets.UTF_8)),
                        new org.xml.sax.helpers.DefaultHandler()))
                .hasMessageContaining("DOCTYPE");
    }

    @Test
    @DisplayName("압축 폭탄 docx 는 풀기 전에 거절된다")
    void zipBombIsRejectedBeforeInflating() throws Exception {
        // 10MB 가 거의 0 으로 압축된다 — 100:1 상한을 한참 넘는다.
        String bomb = "<?xml version=\"1.0\"?><!--" + " ".repeat(10 * 1024 * 1024) + "--><w:document/>";

        assertThatThrownBy(() -> extractor.extract("bomb.docx", RawDocx.withDocumentXml(bomb)))
                .isInstanceOf(FileTextExtractException.class)
                .hasMessageContaining("bomb");
    }

    @Test
    @DisplayName("WriteFile 이 채우는 양식도 압축 폭탄이면 풀기 전에 거절되고, 그때 상한은 우리 값이다")
    void zipBombTemplateIsRejectedBeforeFilling() throws Exception {
        String bomb = "<?xml version=\"1.0\"?><!--" + " ".repeat(10 * 1024 * 1024) + "--><w:document/>";

        Throwable thrown = catchThrowable(() -> WorkspaceTemplateFiller.fillDocx(RawDocx.withDocumentXml(bomb),
                List.of(new WriteFileArgs.Replacement("a", "b"))));

        assertThat(thrown).isNotNull();
        assertThat(stringify(thrown)).containsIgnoringCase("zip bomb");
        assertThat(ZipSecureFile.getMaxEntrySize()).isEqualTo(ZipBombGuard.maxEntryBytes());
        assertThat(ZipSecureFile.getMinInflateRatio()).isEqualTo(ZipBombGuard.minInflateRatio());
    }

    @Test
    @DisplayName("압축 폭탄 pdf 는 페이지를 읽기 전에 거절된다")
    void pdfDecompressionBombIsRejectedBeforeReadingPages() throws Exception {
        // 수백 KB 가 129MB 로 풀린다 — PDFBox 는 stream 하나를 통째로 힙에 푼다.
        byte[] bomb = FileFixtures.pdfWithInflatingContent(129L * 1024 * 1024);

        assertThatThrownBy(() -> extractor.extract("bomb.pdf", bomb))
                .isInstanceOf(FileTextExtractException.class)
                .hasMessageContaining("bomb");
    }

    @Test
    @DisplayName("페이지 상한을 넘는 pdf 는 읽지 않고 사유를 단 약함으로 온다")
    void pdfOverPageLimitSignalsWeak() throws Exception {
        ExtractResult result = extractor.extract("long.pdf", FileFixtures.blankPdf(5_001));

        assertThat(result.extracted()).isFalse();
        assertThat(result.pages()).isEqualTo(5_001);
        assertThat(result.reason()).contains("page read limit");
    }

    @Test
    @DisplayName("한 페이지의 글자가 상한을 넘으면 그 페이지에서 멈추고 사유를 단다")
    void pdfPageOverCharLimitStops() throws Exception {
        byte[] pdf = FileFixtures.pdf("first page is short", "second page is longer than the cap");
        PdfTextExtractor.Limits limits = new PdfTextExtractor.Limits(1 << 20, 1 << 20, 10, 25, 1_000);

        PdfTextExtractor.PdfText result = PdfTextExtractor.extract(pdf, limits);

        assertThat(result.limit()).contains("page 2");
        assertThat(result.text()).contains("first page").doesNotContain("second page");
    }

    @Test
    @DisplayName("모은 글자가 상한을 넘으면 거기서 멈추고 사유를 단다")
    void pdfOverTotalCharLimitStops() throws Exception {
        byte[] pdf = FileFixtures.pdf("first page text", "second page text", "third page text");
        PdfTextExtractor.Limits limits = new PdfTextExtractor.Limits(1 << 20, 1 << 20, 10, 1_000, 25);

        PdfTextExtractor.PdfText result = PdfTextExtractor.extract(pdf, limits);

        assertThat(result.limit()).contains("stopped at page 2 of 3");
        assertThat(result.text()).contains("first page").doesNotContain("second page");
    }

    @Test
    @DisplayName("풀린 part 가 상한을 넘는 docx 는 POI 로 열지 않고 사유를 단다 — 압축비 안의 큰 part 도 힙을 먹는다")
    void docxPartOverInflateLimitIsNotOpened() throws Exception {
        String xml = "<?xml version=\"1.0\"?><w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">"
                + "<w:body><w:p><w:r><w:t>" + "본문 ".repeat(2_000) + "</w:t></w:r></w:p></w:body></w:document>";
        OoxmlLimits limits = new OoxmlLimits(4_096, 1 << 20, 1_000_000);

        DocxTextExtractor.DocxText result = DocxTextExtractor.extract(RawDocx.withDocumentXml(xml), limits);

        assertThat(result.limit()).contains("word/document.xml").contains("inflates past 4096 bytes");
        assertThat(result.text()).isEmpty();
    }

    @Test
    @DisplayName("풀린 part 합계가 상한을 넘는 pptx 는 POI 로 열지 않는다")
    void pptxPartsOverTotalInflateLimitAreNotOpened() throws Exception {
        byte[] pptx = FileFixtures.pptx("box", "cell", "note", "grouped");
        OoxmlLimits limits = new OoxmlLimits(1 << 20, 4_096, 1_000_000);

        PptxTextExtractor.PptxText result = PptxTextExtractor.extract(pptx, limits);

        assertThat(result.limit()).contains("in total");
        assertThat(result.text()).isEmpty();
    }

    @Test
    @DisplayName("pptx 에서 모은 글자가 상한을 넘으면 그 슬라이드에서 멈추고 사유를 단다")
    void pptxOverCharLimitStopsAtSlide() throws Exception {
        byte[] pptx = FileFixtures.pptx("first slide text", "cell", "note", "second slide ".repeat(30));
        OoxmlLimits limits = new OoxmlLimits(1 << 20, 16 << 20, 200);

        PptxTextExtractor.PptxText result = PptxTextExtractor.extract(pptx, limits);

        assertThat(result.limit()).contains("stopped at slide 2 of 2");
        assertThat(result.text()).contains("first slide text").doesNotContain("second slide");
    }

    @Test
    @DisplayName("docx 에서 뽑은 글자가 상한을 넘으면 앞부분만 두고 사유를 단다")
    void docxOverCharLimitSignalsLimit() throws Exception {
        byte[] docx = FileFixtures.docx(null, "x".repeat(500), null, null);
        OoxmlLimits limits = new OoxmlLimits(1 << 20, 16 << 20, 100);

        DocxTextExtractor.DocxText result = DocxTextExtractor.extract(docx, limits);

        assertThat(result.limit()).contains("100 characters");
        assertThat(result.text()).hasSize(100);
    }

    /**
     * POI 가 만든 정상 파일의 {@code part} 에 SYSTEM 엔티티를 선언하고 {@link #MARKER} 를 그 참조로 바꾼다.
     * POI 로는 DOCTYPE 을 쓸 수 없어 zip 을 다시 싼다.
     */
    private static byte[] withExternalEntity(byte[] ooxml, String part, Path secretFile) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        boolean found = false;
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(ooxml));
             ZipOutputStream zip = new ZipOutputStream(out)) {
            for (ZipEntry e = in.getNextEntry(); e != null; e = in.getNextEntry()) {
                byte[] body = in.readAllBytes();
                if (e.getName().equals(part)) {
                    String xml = new String(body, StandardCharsets.UTF_8);
                    assertThat(xml).as(part).contains(MARKER);
                    body = injectEntity(xml, secretFile).getBytes(StandardCharsets.UTF_8);
                    found = true;
                }
                zip.putNextEntry(new ZipEntry(e.getName()));
                zip.write(body);
                zip.closeEntry();
            }
        }
        assertThat(found).as(part).isTrue();
        return out.toByteArray();
    }

    private static String injectEntity(String xml, Path secretFile) {
        int bodyStart = xml.startsWith("<?xml") ? xml.indexOf("?>") + 2 : 0;
        Matcher root = Pattern.compile("<([A-Za-z_][\\w.:-]*)").matcher(xml);
        assertThat(root.find(bodyStart)).isTrue();
        String doctype = "<!DOCTYPE %s [ <!ENTITY xxe SYSTEM \"file://%s\"> ]>"
                .formatted(root.group(1), secretFile.toAbsolutePath());
        return xml.substring(0, bodyStart) + doctype + xml.substring(bodyStart).replace(MARKER, "&xxe;");
    }

    private static String stringify(Throwable t) {
        StringBuilder sb = new StringBuilder();
        for (Throwable c = t; c != null; c = c.getCause()) {
            sb.append(c).append('\n');
        }
        return sb.toString();
    }
}
