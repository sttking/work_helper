package com.daquv.quvi.fileextract;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Locale;

import org.apache.poi.EncryptedDocumentException;
import org.apache.poi.poifs.crypt.Decryptor;
import org.apache.poi.poifs.filesystem.FileMagic;
import org.apache.poi.poifs.filesystem.POIFSFileSystem;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;

import lombok.extern.slf4j.Slf4j;

/**
 * PDF/DOCX/PPTX 파일 → 텍스트. 확장자로 extractor를 고르고 결과가 쓸 만한지 판정한다.
 *
 * <p>확장자로 고르는 이유는 호출 전 게이트(작업 공간의 {@code WorkspaceFileKinds}) 도 확장자로 판정하기 때문이다 —
 * 여기서만 mime 을 보면 게이트가 통과시킨 파일을 여기서 거절하는 창이 생긴다.
 *
 * <p>스레드 안전(무상태).
 */
@Slf4j
public class FileTextExtractor {

    /**
     * 이 길이 미만이면 "사실상 빈 추출" 로 보고 약함 신호. 종전
     * {@code DOCUMENT_EXTRACT_MIN_CHARS} 의 기본값을 그대로 승계한다.
     */
    public static final int DEFAULT_MIN_MEANINGFUL_CHARS = 16;

    private static final String EMPTY_REASON =
            "extracted text is empty or near-empty — likely a scanned/image-only document "
                    + "with no text layer; OCR/multimodal read-path is out of scope";

    private static final String ENCRYPTED_REASON =
            "document is password-protected — decryption is out of scope";

    private final int minMeaningfulChars;

    public FileTextExtractor() {
        this(DEFAULT_MIN_MEANINGFUL_CHARS);
    }

    public FileTextExtractor(int minMeaningfulChars) {
        this.minMeaningfulChars = minMeaningfulChars;
    }

    /**
     * @param content 원본 바이트. base64 디코드·transcode 는 호출자가 끝내고 넘긴다
     * @throws UnsupportedFormatException pdf/docx/pptx 가 아닌 확장자
     * @throws FileTextExtractException   파일이 깨졌거나 형식이 아님 (약함 신호와 구별된다 —
     *                                    이건 "못 읽었다" 지 "읽었는데 비었다" 가 아니다)
     */
    public ExtractResult extract(String filename, byte[] content) {
        String format = extension(filename);
        if (!"pdf".equals(format) && !"docx".equals(format) && !"pptx".equals(format)) {
            throw new UnsupportedFormatException(
                    "unsupported document format for extraction: '" + filename + "' (pdf/docx/pptx only)");
        }
        try {
            if ("pdf".equals(format)) {
                PdfTextExtractor.PdfText pdf = PdfTextExtractor.extract(content);
                if (pdf.failedPages() > 0) {
                    log.warn("document extract skipped unreadable pages: file='{}' format={} failedPages={} pages={} "
                            + "first={}", filename, format, pdf.failedPages(), pdf.pages(), pdf.firstPageError());
                }
                return judge(format, pdf.text(), pdf.pages(), pdf.limit(), filename);
            }
            // 암호 걸린 docx·pptx 는 zip 이 아니라 OLE2 다. POI XWPF/XSLF 에 그대로 넘기면 암호 예외가 아니라
            // OLE2NotOfficeXmlFileException("HSSF instead of XSSF") 이 나서 "깨진 파일" 로 보고된다 — 열기 전에 가른다.
            if (FileMagic.valueOf(content) == FileMagic.OLE2) {
                if (hasEncryptionInfo(content)) {
                    return encrypted(filename, format);
                }
                throw new IOException("not a " + format + " — an OLE2 file without encryption, likely a legacy "
                        + "binary Office file renamed to ." + format + "; save it as ." + format + " and upload it again");
            }
            if ("pptx".equals(format)) {
                PptxTextExtractor.PptxText pptx = PptxTextExtractor.extract(content);
                return judge(format, pptx.text(), pptx.slides(), pptx.limit(), filename);
            }
            DocxTextExtractor.DocxText docx = DocxTextExtractor.extract(content);
            return judge(format, docx.text(), null, docx.limit(), filename);
        } catch (InvalidPasswordException | EncryptedDocumentException e) {
            return encrypted(filename, format);
        } catch (IOException | RuntimeException e) {
            throw new FileTextExtractException(
                    "document extract 실패 (file=" + filename + "): " + e.getMessage(), e);
        }
    }

    private static ExtractResult encrypted(String filename, String format) {
        log.info("document extract encrypted: file='{}' format={}", filename, format);
        return ExtractResult.weak(format, "", null, ENCRYPTED_REASON);
    }

    private static boolean hasEncryptionInfo(byte[] content) throws IOException {
        try (POIFSFileSystem fs = new POIFSFileSystem(new ByteArrayInputStream(content))) {
            return fs.getRoot().hasEntry(Decryptor.DEFAULT_POIFS_ENTRY);
        }
    }

    private ExtractResult judge(String format, String raw, Integer pages, String limit, String filename) {
        String text = raw == null ? "" : raw.strip();
        if (limit != null) {
            log.warn("document extract stopped at limit: file='{}' format={} reason={}", filename, format, limit);
            return ExtractResult.weak(format, text, pages, limit);
        }
        if (text.length() < minMeaningfulChars) {
            log.info("document extract weak: file='{}' format={} chars={}", filename, format, text.length());
            return ExtractResult.weak(format, text, pages, EMPTY_REASON);
        }
        log.info("document extract: file='{}' format={} chars={} pages={}",
                filename, format, text.length(), pages);
        return ExtractResult.ok(format, text, pages);
    }

    private static String extension(String filename) {
        if (filename == null) {
            return "";
        }
        int dot = filename.lastIndexOf('.');
        return dot < 0 ? "" : filename.substring(dot + 1).toLowerCase(Locale.ROOT);
    }
}
