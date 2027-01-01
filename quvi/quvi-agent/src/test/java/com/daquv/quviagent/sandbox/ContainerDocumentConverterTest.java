package com.daquv.quviagent.sandbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.openxml4j.opc.PackagePart;
import org.apache.poi.openxml4j.opc.PackagingURIHelper;
import org.apache.poi.openxml4j.opc.TargetMode;
import org.apache.poi.xslf.usermodel.SlideLayout;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFSheet;
import org.apache.poi.xslf.usermodel.XSLFSlideLayout;
import org.apache.poi.xslf.usermodel.XSLFSlideMaster;
import org.apache.poi.xslf.usermodel.XSLFTextRun;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRelation;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.StylesDocument;

import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.workspace.DocumentConverter.Conversion;
import com.daquv.quviagent.workspace.DocumentConverter.Converted;
import com.daquv.quviagent.workspace.PreviewException;
import com.daquv.quviagent.workspace.PreviewException.Reason;

/**
 * invariant — a document someone else made is opened only in a container of its own that is closed on every side: no network even
 * where the deployment names one, nothing of the host or of a session mounted, a memory and process ceiling always; the document
 * goes in and the result comes out as a stream, and how the container ended is told apart.
 *
 * Rule: SBX-I21
 */
class ContainerDocumentConverterTest {

    // 배포가 네트워크와 미러를 이름 줬고 메모리 상한은 정하지 않은 샌드박스.
    private static final SandboxSettings SETTINGS = new SandboxSettings(SandboxTier.TIER_1, "docker", "registry/sandbox:1", "", "1", 0,
            "64m", Duration.ZERO, Duration.ZERO, "", null, false, "tools-net", "http://mirror");

    @TempDir
    Path dir;

    private final FakeDocker docker = new FakeDocker();
    private final ContainerDocumentConverter converter = new ContainerDocumentConverter(docker, SETTINGS, "1g", 60);

    @Test
    void theContainerIsClosedOnEverySideAndMountsNothing() throws Exception {
        docker.nextStreamOut = "%PDF-1.7".getBytes(StandardCharsets.UTF_8);
        Path file = Files.writeString(dir.resolve("a; rm -rf ~.docx"), "the document");

        assertThat(converter.convert(file, Conversion.DOCX_TO_PDF).bytes()).isEqualTo(docker.nextStreamOut);

        List<String> run = docker.streams.get(0).args();
        assertThat(run).startsWith("run", "--rm", "-i").contains("--read-only");
        assertThat(run).containsSubsequence("--network", "none").doesNotContain("tools-net");
        assertThat(run).containsSubsequence("--cap-drop", "ALL").containsSubsequence("--security-opt", "no-new-privileges");
        assertThat(run).containsSubsequence("--user", "65534:65534").containsSubsequence("--pids-limit", "256");
        assertThat(run).containsSubsequence("--memory", "1g", "--memory-swap", "1g");
        assertThat(run).doesNotContain("--mount", "-v", "--volume", "-e", "--env", "--privileged", "--cap-add");
        assertThat(run).as("the file's name is someone else's text").noneMatch(a -> a.contains("rm -rf"));
        assertThat(docker.streams.get(0).stdin()).isEqualTo("the document".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void theFontsTheImageLacksAreToldBesideTheResult() throws Exception {
        docker.nextStreamOut = "%PDF-1.7".getBytes(StandardCharsets.UTF_8);
        Path file = Files.writeString(dir.resolve("a.pptx"), "x");
        docker.nextStream = new DockerResult(0, "convert in.pptx -> in.pdf\nquring-missing-fonts:배민 한나\tGotham, Book\n", 0, false);
        assertThat(converter.convert(file, Conversion.PPTX_TO_PDF).missingFonts()).containsExactly("배민 한나", "Gotham, Book");
        docker.nextStream = new DockerResult(0, "convert in.pptx -> in.pdf\n", 0, false);
        assertThat(converter.convert(file, Conversion.PPTX_TO_PDF).missingFonts()).isEmpty();
    }

    @Test
    void howTheContainerEndedIsToldApart() throws Exception {
        assertThat(endedWith(new DockerResult(3, "", 0, false))).isEqualTo(Reason.BROKEN);
        assertThat(endedWith(new DockerResult(124, "", 0, false))).isEqualTo(Reason.TOO_HEAVY);
        assertThat(endedWith(new DockerResult(137, "", 0, false))).isEqualTo(Reason.TOO_HEAVY);
        assertThat(endedWith(new DockerResult(-1, "", 0, true))).isEqualTo(Reason.TOO_HEAVY);
        assertThat(endedWith(new DockerResult(125, "no such image", 13, false))).isEqualTo(Reason.FAILED);
        assertThat(endedWith(new DockerResult(0, "", 0, false))).as("nothing came out").isEqualTo(Reason.FAILED);
        docker.nextStreamOut = new byte[64 * 1024 * 1024 + 1];
        assertThat(endedWith(new DockerResult(0, "", 0, false))).isEqualTo(Reason.TOO_HEAVY);
        docker.down = true;
        assertThat(endedWith(new DockerResult(0, "", 0, false))).isEqualTo(Reason.FAILED);
    }

    /** 스크립트 자체는 LibreOffice 가 있는 자리에서만 돈다 — docker 대신 같은 인자의 스크립트를 이 박스에서 돌린다. */
    @Test
    void theScriptTurnsAKoreanDocumentIntoAPdfAndRefusesWhatIsNotOne() throws Exception {
        ContainerDocumentConverter real = onThisBox();

        Converted made = real.convert(docx("가나다 똠방각하"), Conversion.DOCX_TO_PDF);
        byte[] pdf = made.bytes();
        assertThat(made.missingFonts()).as("a font no machine has, named as the document names it").contains("없는 글꼴 & 체")
                .doesNotContain("Noto Sans CJK KR");

        try (PDDocument read = Loader.loadPDF(pdf)) {
            assertThat(new PDFTextStripper().getText(read)).contains("가나다 똠방각하");
        }
        Path broken = Files.writeString(dir.resolve("b.docx"), "<html>not a document</html>");
        assertThat(catchThrowableOfType(PreviewException.class, () -> real.convert(broken, Conversion.DOCX_TO_PDF)).reason())
                .isEqualTo(Reason.BROKEN);
    }

    @Test
    void theScriptTurnsOldFormatsIntoAPdfToo() throws Exception {
        ContainerDocumentConverter real = onThisBox();
        Path words = docx("가나다 똠방각하");
        for (String[] old : new String[][] {{"doc", "doc:MS Word 97", "DOC_TO_PDF"}, {"rtf", "rtf:Rich Text Format", "RTF_TO_PDF"}}) {
            try (PDDocument read = Loader.loadPDF(real.convert(saved(words, old[0], old[1]), Conversion.valueOf(old[2])).bytes())) {
                assertThat(new PDFTextStripper().getText(read)).as(old[0]).contains("가나다 똠방각하");
            }
        }
        try (PDDocument read = Loader.loadPDF(real.convert(saved(pptxWithMasterFont(), "ppt", "ppt:MS PowerPoint 97"),
                Conversion.PPT_TO_PDF).bytes())) {
            assertThat(new PDFTextStripper().getText(read)).contains("제목 Title");
        }
    }

    private Path saved(Path file, String extension, String filter) throws Exception {
        Process soffice = new ProcessBuilder("/usr/bin/soffice", "-env:UserInstallation=" + dir.resolve("lo").toUri(), "--headless",
                "--convert-to", filter, "--outdir", dir.toString(), file.toString())
                .redirectErrorStream(true).redirectOutput(dir.resolve("soffice.log").toFile()).start();
        assertThat(soffice.waitFor(60, TimeUnit.SECONDS)).isTrue();
        return dir.resolve(file.getFileName().toString().replaceFirst("\\.[^.]+$", "." + extension));
    }

    @Test
    void aFontAStyleOrAMasterSetsIsToldAndOneNothingUsesIsNot() throws Exception {
        ContainerDocumentConverter real = onThisBox();

        assertThat(real.convert(styledDocx(), Conversion.DOCX_TO_PDF).missingFonts())
                .contains("없는 바탕 스타일 글꼴", "없는 테마 본문 글꼴")
                .doesNotContain("안 쓰는 스타일 글꼴", "안 쓰는 테마 제목 글꼴");
        assertThat(real.convert(pptxWithMasterFont(), Conversion.PPTX_TO_PDF).missingFonts())
                .contains("없는 마스터 글꼴", "없는 레이아웃 글꼴").doesNotContain("안 쓰는 레이아웃 글꼴");
    }

    private ContainerDocumentConverter onThisBox() throws IOException {
        assumeTrue(Files.isExecutable(Path.of("/usr/bin/soffice")), "no LibreOffice here");
        Path shim = Files.writeString(dir.resolve("docker"), "#!/bin/sh\nwhile [ \"$1\" != -c ]; do shift; done\nexec sh \"$@\"\n");
        Files.setPosixFilePermissions(shim, PosixFilePermissions.fromString("rwx------"));
        return new ContainerDocumentConverter(new CliDocker(shim.toString()), SETTINGS, "1g", 60);
    }

    private Path styledDocx() throws Exception {
        String w = "xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"";
        try (XWPFDocument document = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            document.createStyles().setStyles(StylesDocument.Factory.parse("<w:styles " + w + "><w:docDefaults><w:rPrDefault><w:rPr>"
                    + "<w:rFonts w:asciiTheme=\"minorHAnsi\" w:hAnsiTheme=\"minorHAnsi\"/></w:rPr></w:rPrDefault></w:docDefaults>"
                    + style("Base", "", "없는 바탕 스타일 글꼴") + style("Title1", "<w:basedOn w:val=\"Base\"/>", null)
                    + style("Unused", "", "안 쓰는 스타일 글꼴") + "</w:styles>").getStyles());
            XWPFParagraph title = document.createParagraph();
            title.setStyle("Title1");
            title.createRun().setText("제목 Title");
            PackagePart theme = document.getPackage().createPart(PackagingURIHelper.createPartName("/word/theme/theme1.xml"),
                    "application/vnd.openxmlformats-officedocument.theme+xml");
            document.getPackagePart().addRelationship(theme.getPartName(), TargetMode.INTERNAL, XWPFRelation.THEME.getRelation());
            try (OutputStream to = theme.getOutputStream()) {
                to.write(("<a:theme xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" name=\"t\"><a:themeElements>"
                        + "<a:fontScheme name=\"f\"><a:majorFont><a:latin typeface=\"안 쓰는 테마 제목 글꼴\"/><a:ea typeface=\"\"/></a:majorFont>"
                        + "<a:minorFont><a:latin typeface=\"없는 테마 본문 글꼴\"/><a:ea typeface=\"\"/></a:minorFont></a:fontScheme>"
                        + "</a:themeElements></a:theme>").getBytes(StandardCharsets.UTF_8));
            }
            document.write(out);
            return Files.write(dir.resolve("styled.docx"), out.toByteArray());
        }
    }

    private static String style(String id, String basedOn, String font) {
        return "<w:style w:type=\"paragraph\" w:styleId=\"" + id + "\"><w:name w:val=\"" + id + "\"/>" + basedOn
                + (font == null ? "" : "<w:rPr><w:rFonts w:ascii=\"" + font + "\" w:hAnsi=\"" + font + "\"/></w:rPr>") + "</w:style>";
    }

    private Path pptxWithMasterFont() throws IOException {
        try (XMLSlideShow show = new XMLSlideShow(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            XSLFSlideMaster master = show.getSlideMasters().get(0);
            XSLFSlideLayout used = master.getLayout(SlideLayout.TITLE_AND_CONTENT);
            fontOf(master, "없는 마스터 글꼴");
            fontOf(used, "없는 레이아웃 글꼴");
            fontOf(master.getLayout(SlideLayout.BLANK), "안 쓰는 레이아웃 글꼴");
            show.createSlide(used).getPlaceholder(0).setText("제목 Title");
            show.write(out);
            return Files.write(dir.resolve("master.pptx"), out.toByteArray());
        }
    }

    private static void fontOf(XSLFSheet sheet, String font) {
        XSLFTextRun run = sheet.createTextBox().addNewTextParagraph().addNewTextRun();
        run.setText("x");
        run.setFontFamily(font);
    }

    private Path docx(String words) throws IOException {
        try (XWPFDocument document = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            XWPFRun run = document.createParagraph().createRun();
            run.setText(words);
            run.setFontFamily("없는 글꼴 & 체");
            XWPFRun known = document.createParagraph().createRun();
            known.setText(words);
            known.setFontFamily("Noto Sans CJK KR");
            document.write(out);
            return Files.write(dir.resolve("a.docx"), out.toByteArray());
        }
    }

    private Reason endedWith(DockerResult result) throws IOException {
        docker.nextStream = result;
        Path file = Files.writeString(dir.resolve("x.pptx"), "x");
        return catchThrowableOfType(PreviewException.class, () -> converter.convert(file, Conversion.PPTX_TO_PDF)).reason();
    }
}
