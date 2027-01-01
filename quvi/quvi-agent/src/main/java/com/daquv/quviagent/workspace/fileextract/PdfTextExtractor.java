package com.daquv.quviagent.workspace.fileextract;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDocument;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObjectKey;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.filter.Filter;
import org.apache.pdfbox.filter.FilterFactory;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;

/**
 * pdf → 텍스트 (PDFBox).
 *
 * <p>업로드 게이트({@code quvi.agent.workspace.max-file-bytes})는 <i>압축된</i> 크기만 본다. 그래서 풀린 stream 크기,
 * 페이지 수, 글자 수에 여기서 상한을 둔다 — OOXML 쪽 {@link OoxmlLimits} 의 PDF 짝이다.
 */
public final class PdfTextExtractor {

    private static final Logger log = LoggerFactory.getLogger(PdfTextExtractor.class);

    /**
     * @param pages 페이지 수. 개별 페이지 추출 실패가 있었어도 전체 페이지 수를 그대로 센다
     * @param limit 상한에 걸려 읽기를 멈췄으면 그 사유, 아니면 null. null 이 아니면 {@code text} 는 앞부분뿐이다
     * @param failedPages 추출에 실패해 비운 페이지 수. 상한에 걸려 멈췄으면 멈출 때까지 센 수
     * @param firstPageError 첫 실패 페이지의 번호와 예외. {@code failedPages == 0} 이면 null
     */
    public record PdfText(String text, int pages, String limit, int failedPages, String firstPageError) {}

    /** 한 쪽에서 읽는 글자 수의 상한. */
    public static final int MAX_PAGE_CHARS = 200_000;

    /** 상한 묶음. 테스트가 작은 값으로 같은 경로를 밟으려고 주입한다. */
    record Limits(long streamBytes, long totalStreamBytes, int pages, int pageChars, int chars) {

        // stream 하나: ZipBombGuard 와 같은 자리(업로드 캡 10MB × 실무 압축비). 합계: CPU 를 묶는다.
        // 페이지: 페이지마다 PDFTextStripper 가 페이지 트리를 처음부터 훑어 페이지 수의 제곱으로 느려진다.
        // 페이지 글자: 글자 하나가 TextPosition 객체 하나(수백 바이트)라 이게 곧 그 페이지의 힙이다.
        static final Limits DEFAULT = new Limits(
                128L * 1024 * 1024, 512L * 1024 * 1024, 5_000, MAX_PAGE_CHARS, 20_000_000);
    }

    // 텍스트 추출이 푸는 filter 만 잰다. 이미지 filter(DCT·JPX·JBIG2·CCITT)는 텍스트 추출이 풀지 않는다.
    private static final Set<COSName> GENERAL_FILTERS = Set.of(
            COSName.FLATE_DECODE, COSName.FLATE_DECODE_ABBREVIATION,
            COSName.LZW_DECODE, COSName.LZW_DECODE_ABBREVIATION,
            COSName.ASCII_HEX_DECODE, COSName.ASCII_HEX_DECODE_ABBREVIATION,
            COSName.ASCII85_DECODE, COSName.ASCII85_DECODE_ABBREVIATION,
            COSName.RUN_LENGTH_DECODE, COSName.RUN_LENGTH_DECODE_ABBREVIATION);

    private PdfTextExtractor() {
    }

    /**
     * 페이지 하나가 깨져도 던지지 않는다 — 그 페이지만 비우고 끝까지 읽어 몇 장이 깨졌는지 센다.
     * {@code failedPages > 0} 이면 {@code text} 는 온전한 문서가 아니다. 호출자는 온전한 것처럼 내주지 않는다.
     *
     * @throws IOException 깨진 파일, 또는 풀린 stream 이 상한을 넘는 압축 폭탄. 페이지·글자 상한은 예외가 아니라
     *                     {@link PdfText#limit()} 로 온다
     */
    public static PdfText extract(byte[] content) throws IOException {
        return extract(content, Limits.DEFAULT);
    }

    static PdfText extract(byte[] content, Limits limits) throws IOException {
        try (PDDocument document = Loader.loadPDF(content)) {
            int pageCount = document.getNumberOfPages();
            if (pageCount > limits.pages()) {
                return new PdfText("", pageCount, "pdf has " + pageCount + " pages — over the "
                        + limits.pages() + "-page read limit; split the file and upload the parts", 0, null);
            }
            checkDecodedSize(document.getDocument(), limits);
            List<String> parts = new ArrayList<>(pageCount);
            long chars = 0;
            // 깨진 페이지가 많은 문서는 페이지마다 WARN 을 남기면 상한(수천 장)까지 같은 줄로 log 를 덮고, 그 줄엔
            // 파일 이름이 없어 동시 업로드 중 어느 파일인지 모른다 — 세기만 하고 파일 이름과 한 줄은 호출자가 남긴다.
            int failedPages = 0;
            String firstPageError = null;
            for (int page = 1; page <= pageCount; page++) {
                String text;
                try {
                    PDFTextStripper stripper = new PageCappedStripper(limits.pageChars());
                    stripper.setStartPage(page);
                    stripper.setEndPage(page);
                    text = stripper.getText(document);
                } catch (PageTooDense e) {
                    return new PdfText(String.join("\n\n", parts), pageCount, "pdf page " + page
                            + " carries over " + limits.pageChars() + " characters — far past a real page; not read",
                            failedPages, firstPageError);
                } catch (IOException | RuntimeException e) {
                    log.debug("pdf page extract failed (page={}): {}", page, e.toString());
                    if (failedPages++ == 0) {
                        firstPageError = "page " + page + ": " + e;
                    }
                    text = "";
                }
                chars += text.length();
                if (chars > limits.chars()) {
                    return new PdfText(String.join("\n\n", parts), pageCount, "pdf text runs past "
                            + limits.chars() + " characters (stopped at page " + page + " of " + pageCount
                            + ") — split the file and upload the parts", failedPages, firstPageError);
                }
                parts.add(text);
            }
            return new PdfText(String.join("\n\n", parts), pageCount, null, failedPages, firstPageError);
        }
    }

    /** 글을 뽑는 것 말고 다른 일로 여는 pdf 도 같은 상한을 지킨다 — 쪽을 읽기 전에 부른다. */
    public static void requireReadableSize(PDDocument document) throws IOException {
        checkDecodedSize(document.getDocument(), Limits.DEFAULT);
    }

    // PDFBox 는 stream 을 읽을 때 통째로 힙 버퍼에 푼다 — StreamCache(MemoryUsageSetting)는 쓰기용이라 이걸 묶지 못한다.
    // 그래서 페이지를 읽기 전에 텍스트 추출이 풀 stream 을 버리는 sink 로 먼저 풀어 크기만 잰다.
    // 남는 구멍: object stream·xref stream 은 Loader 가 문서를 여는 중에 풀어서 여기까지 오지 않는다.
    private static void checkDecodedSize(COSDocument cos, Limits limits) throws IOException {
        long total = 0;
        for (COSObjectKey key : List.copyOf(cos.getXrefTable().keySet())) {
            COSBase object;
            try {
                object = cos.getObjectFromPool(key).getObject();
            } catch (RuntimeException e) {
                continue; // 깨진 객체는 텍스트 추출도 건너뛴다 — 여기서 문서를 실패시킬 이유가 아니다
            }
            if (!(object instanceof COSStream stream)) {
                continue;
            }
            List<COSName> filters = textPathFilters(stream);
            if (filters.isEmpty()) {
                continue;
            }
            long size = decodedSize(stream, filters, limits.streamBytes());
            if (size > limits.streamBytes()) {
                throw new IOException("pdf stream " + key + " decodes past " + limits.streamBytes()
                        + " bytes — decompression bomb, not read");
            }
            total += size;
            if (total > limits.totalStreamBytes()) {
                throw new IOException("pdf streams decode past " + limits.totalStreamBytes()
                        + " bytes in total — decompression bomb, not read");
            }
        }
    }

    /** 텍스트 추출이 풀지 않는 stream(이미지·첨부 파일·필터 없음)이면 빈 목록. */
    private static List<COSName> textPathFilters(COSStream stream) {
        if (COSName.IMAGE.equals(stream.getCOSName(COSName.SUBTYPE))
                || COSName.EMBEDDED_FILE.equals(stream.getCOSName(COSName.TYPE))) {
            return List.of();
        }
        COSBase raw = stream.getFilters();
        List<COSName> names = new ArrayList<>();
        if (raw instanceof COSName name) {
            names.add(name);
        } else if (raw instanceof COSArray array) {
            for (COSBase item : array) {
                if (!(item instanceof COSName name)) {
                    return List.of();
                }
                names.add(name);
            }
        }
        return GENERAL_FILTERS.containsAll(names) ? names : List.of();
    }

    /** @return 풀린 바이트 수. {@code cap} 을 넘으면 cap 보다 큰 값에서 멈춘다. 깨진 stream 은 풀린 데까지 */
    private static long decodedSize(COSStream stream, List<COSName> filters, long cap) throws IOException {
        InputStream input = stream.createRawInputStream();
        for (int i = 0; i < filters.size(); i++) {
            boolean last = i == filters.size() - 1;
            CappedSink sink = new CappedSink(cap, !last);
            Filter filter = FilterFactory.INSTANCE.getFilter(filters.get(i));
            try (InputStream in = input) {
                filter.decode(in, sink, stream, i);
            } catch (IOException | RuntimeException e) {
                return sink.count; // 상한 초과든 깨진 stream 이든 지금까지 센 값이 답이다
            }
            if (last) {
                return sink.count;
            }
            input = new ByteArrayInputStream(sink.kept.toByteArray());
        }
        return 0;
    }

    /** 센 바이트가 cap 을 넘으면 던진다. 중간 단계면 다음 filter 에 넘길 바이트를 cap 까지만 쥔다. */
    private static final class CappedSink extends OutputStream {
        private final long cap;
        private final ByteArrayOutputStream kept;
        private long count;

        CappedSink(long cap, boolean keep) {
            this.cap = cap;
            this.kept = keep ? new ByteArrayOutputStream() : null;
        }

        @Override
        public void write(int b) throws IOException {
            write(new byte[]{(byte) b}, 0, 1);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            count += len;
            if (count > cap) {
                throw new IOException("decoded past " + cap + " bytes");
            }
            if (kept != null) {
                kept.write(b, off, len);
            }
        }
    }

    private static final class PageCappedStripper extends PDFTextStripper {
        private final int maxChars;
        private int seen;

        PageCappedStripper(int maxChars) {
            this.maxChars = maxChars;
        }

        @Override
        protected void processTextPosition(TextPosition text) {
            if (++seen > maxChars) {
                throw new PageTooDense();
            }
            super.processTextPosition(text);
        }
    }

    private static final class PageTooDense extends RuntimeException {
        PageTooDense() {
            super(null, null, false, false);
        }
    }
}
