package com.daquv.quviagent.workspace.fileextract;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;

import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveInputStream;

/**
 * docx·pptx 의 풀린 크기·글자 수 상한 — {@link PdfTextExtractor.Limits} 의 OOXML 짝.
 *
 * <p>{@link ZipBombGuard} 는 압축비와 엔트리 하나의 절대 상한만 본다. 그 상한은 POI 전역이라 xlsx SAX 읽기도 같이 쓰므로
 * 낮출 수 없다 — 그래서 1MB 남짓한 docx 가 100:1 안에서 128MB 짜리 part 를 품을 수 있다. POI 는 입력 stream 으로 열면
 * 모든 part 를 풀어 힙에 쥐고 XML part 를 XmlBeans DOM 으로 펼치므로(풀린 크기의 몇 배), 열기 전에 여기서 잰다.
 */
record OoxmlLimits(long partBytes, long totalBytes, int chars) {

    // part 하나 32MB 의 XML 이면 글자로 수백만 자 — 실제 문서가 닿는 자리가 아니다. 합계는 이미지·노트까지 다 센다.
    // 글자: PDF 와 같은 자리.
    static final OoxmlLimits DEFAULT = new OoxmlLimits(32L * 1024 * 1024, 64L * 1024 * 1024, 20_000_000);

    private static final byte[] ZIP_MAGIC = {'P', 'K', 3, 4};

    /**
     * @return 상한을 넘으면 그 사유, 아니면 null. zip 이 아니면 재지 않고 POI 판정에 맡긴다 (OLE2 — 암호 문서 — 는 {@link FileTextExtractor} 가 먼저 가른다)
     * @throws IOException 깨진 zip — POI 도 같은 {@link ZipArchiveInputStream} 으로 읽으므로 POI 가 열 파일을 여기서 막지 않는다
     */
    String inflateLimit(String format, byte[] content) throws IOException {
        if (!startsWithZipMagic(content)) {
            return null;
        }
        long total = 0;
        byte[] buffer = new byte[64 * 1024];
        try (ZipArchiveInputStream zip = new ZipArchiveInputStream(new ByteArrayInputStream(content))) {
            for (ZipArchiveEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                long size = inflatedSize(zip, buffer, partBytes);
                if (size > partBytes) {
                    return format + " part '" + entry.getName() + "' inflates past " + partBytes
                            + " bytes — not read; split the file and upload the parts";
                }
                total += size;
                if (total > totalBytes) {
                    return format + " parts inflate past " + totalBytes
                            + " bytes in total — not read; split the file and upload the parts";
                }
            }
        }
        return null;
    }

    String charLimit(String format, String where) {
        return format + " text runs past " + chars + " characters" + (where == null ? "" : " (" + where + ")")
                + " — split the file and upload the parts";
    }

    /** @return 풀린 바이트 수. {@code cap} 을 넘으면 cap 보다 큰 값에서 멈춘다 */
    private static long inflatedSize(InputStream in, byte[] buffer, long cap) throws IOException {
        long count = 0;
        for (int n = in.read(buffer); n >= 0 && count <= cap; n = in.read(buffer)) {
            count += n;
        }
        return count;
    }

    private static boolean startsWithZipMagic(byte[] content) {
        if (content == null || content.length < ZIP_MAGIC.length) {
            return false;
        }
        for (int i = 0; i < ZIP_MAGIC.length; i++) {
            if (content[i] != ZIP_MAGIC[i]) {
                return false;
            }
        }
        return true;
    }
}
