package com.daquv.quviagent.workspace.fileextract;

import java.awt.geom.Rectangle2D;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.poifs.crypt.EncryptionInfo;
import org.apache.poi.poifs.crypt.EncryptionMode;
import org.apache.poi.poifs.crypt.Encryptor;
import org.apache.poi.poifs.filesystem.POIFSFileSystem;
import org.apache.poi.wp.usermodel.HeaderFooterType;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFGroupShape;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTable;
import org.apache.poi.xslf.usermodel.XSLFTextBox;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFTable;

/** 테스트용 문서를 그 자리에서 만든다 — 바이너리 픽스처를 repo 에 두면 무엇이 들었는지 안 보인다. */
final class FileFixtures {

    private FileFixtures() {
    }

    /** @param lines 페이지 하나에 한 줄씩. 빈 배열이면 텍스트 레이어가 없는 페이지 하나 */
    static byte[] pdf(String... lines) throws IOException {
        try (PDDocument document = new PDDocument()) {
            for (String line : lines.length == 0 ? new String[]{null} : lines) {
                PDPage page = new PDPage();
                document.addPage(page);
                if (line == null) {
                    continue;
                }
                try (PDPageContentStream cs = new PDPageContentStream(document, page)) {
                    cs.beginText();
                    cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                    cs.newLineAtOffset(50, 700);
                    cs.showText(line);
                    cs.endText();
                }
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        }
    }

    /** 빈 페이지 {@code count} 장. */
    static byte[] blankPdf(int count) throws IOException {
        try (PDDocument document = new PDDocument()) {
            for (int i = 0; i < count; i++) {
                document.addPage(new PDPage());
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        }
    }

    /** 페이지 하나의 content stream 이 풀면 공백 {@code inflatedBytes} 바이트가 되는 pdf. 압축된 채로 만들어 힙에 펼치지 않는다. */
    static byte[] pdfWithInflatingContent(long inflatedBytes) throws IOException {
        ByteArrayOutputStream deflated = new ByteArrayOutputStream();
        try (DeflaterOutputStream out = new DeflaterOutputStream(deflated, new Deflater(Deflater.BEST_COMPRESSION))) {
            byte[] chunk = new byte[64 * 1024];
            Arrays.fill(chunk, (byte) ' ');
            for (long left = inflatedBytes; left > 0; left -= chunk.length) {
                out.write(chunk, 0, (int) Math.min(chunk.length, left));
            }
        }
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage();
            document.addPage(page);
            COSStream contents = document.getDocument().createCOSStream();
            contents.setItem(COSName.FILTER, COSName.FLATE_DECODE);
            try (OutputStream raw = contents.createRawOutputStream()) {
                deflated.writeTo(raw);
            }
            page.setContents(new PDStream(contents));
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        }
    }

    /** 텍스트 {@code line} 한 페이지 뒤에, descendant font 없는 Type0 글꼴을 써서 PDFBox 가 읽다 던지는 페이지 {@code unreadable} 장. */
    static byte[] pdfWithUnreadablePages(String line, int unreadable) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdf(line))) {
            for (int i = 0; i < unreadable; i++) {
                COSDictionary font = new COSDictionary();
                font.setItem(COSName.TYPE, COSName.FONT);
                font.setItem(COSName.SUBTYPE, COSName.TYPE0);
                font.setItem(COSName.BASE_FONT, COSName.getPDFName("Broken"));
                COSDictionary fonts = new COSDictionary();
                fonts.setItem(COSName.getPDFName("F1"), font);
                COSDictionary resources = new COSDictionary();
                resources.setItem(COSName.FONT, fonts);
                PDPage page = new PDPage();
                page.setResources(new PDResources(resources));
                document.addPage(page);
                COSStream contents = document.getDocument().createCOSStream();
                try (OutputStream raw = contents.createOutputStream()) {
                    raw.write("BT /F1 12 Tf (x) Tj ET".getBytes(StandardCharsets.US_ASCII));
                }
                page.setContents(new PDStream(contents));
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        }
    }

    /** 머리말 · 문단 · 1x2 표 · 꼬리말 을 모두 담은 docx. null 인 자리는 만들지 않는다. */
    static byte[] docx(String header, String body, String cell, String footer) throws IOException {
        try (XWPFDocument document = new XWPFDocument()) {
            if (header != null) {
                document.createHeader(HeaderFooterType.DEFAULT)
                        .createParagraph().createRun().setText(header);
            }
            if (body != null) {
                document.createParagraph().createRun().setText(body);
            }
            if (cell != null) {
                XWPFTable table = document.createTable(1, 2);
                table.getRow(0).getCell(0).setText(cell);
            }
            if (footer != null) {
                document.createFooter(HeaderFooterType.DEFAULT)
                        .createParagraph().createRun().setText(footer);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.write(out);
            return out.toByteArray();
        }
    }

    /** 슬라이드 둘 — 첫 장은 글 상자·1x2 표·발표자 노트, 둘째 장은 그룹 안의 글 상자. */
    static byte[] pptx(String box, String cell, String note, String grouped) throws IOException {
        try (XMLSlideShow show = new XMLSlideShow()) {
            XSLFSlide first = show.createSlide();
            XSLFTextBox text = first.createTextBox();
            text.setAnchor(new Rectangle2D.Double(10, 10, 300, 50));
            text.setText(box);
            XSLFTable table = first.createTable(1, 2);
            table.setAnchor(new Rectangle2D.Double(10, 100, 300, 50));
            table.getCell(0, 0).setText(cell);
            show.getNotesSlide(first).getPlaceholder(1).setText(note);
            XSLFSlide second = show.createSlide();
            XSLFGroupShape group = second.createGroup();
            group.setAnchor(new Rectangle2D.Double(10, 10, 300, 50));
            XSLFTextBox inner = group.createTextBox();
            inner.setAnchor(new Rectangle2D.Double(10, 10, 300, 50));
            inner.setText(grouped);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            show.write(out);
            return out.toByteArray();
        }
    }

    /** Office 가 "암호로 보호" 로 저장한 모양 — {@code ooxml} 을 agile 암호화해 OLE2 컨테이너에 담는다. */
    static byte[] encrypted(byte[] ooxml) throws Exception {
        try (POIFSFileSystem fs = new POIFSFileSystem()) {
            Encryptor encryptor = new EncryptionInfo(EncryptionMode.agile).getEncryptor();
            encryptor.confirmPassword("secret");
            try (OutputStream out = encryptor.getDataStream(fs)) {
                out.write(ooxml);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            fs.writeFilesystem(out);
            return out.toByteArray();
        }
    }

    /** 암호 없는 OLE2 — 확장자만 바꾼 옛 바이너리 Office 파일의 모양. */
    static byte[] plainOle2() throws IOException {
        try (POIFSFileSystem fs = new POIFSFileSystem()) {
            fs.createDocument(new ByteArrayInputStream(new byte[]{1, 2, 3}), "WordDocument");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            fs.writeFilesystem(out);
            return out.toByteArray();
        }
    }
}
