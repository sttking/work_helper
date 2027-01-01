package com.daquv.quviagent.workspace;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;

import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipFile;

import com.daquv.quviagent.workspace.PreviewException.Reason;

/** zip 에 무엇이 들었는지 — 차례만 읽고 풀지 않는다. 암호가 걸린 zip 도 이름은 보인다. */
final class ZipListing {

    static final int MAX_SHOWN = 2000;
    // 차례는 메모리에 다 편다.
    private static final int MAX_FILES = 200_000;
    private static final int DIRECTORY_HEAD_BYTES = 46;
    private static final Charset MS949 = Charset.forName("MS949");

    private ZipListing() {
    }

    static FilePreview.Archive of(Path file) throws IOException {
        requireBounded(file);
        List<FilePreview.Packed> shown = new ArrayList<>();
        int files = 0;
        boolean locked = false;
        try (ZipFile zip = ZipFile.builder().setPath(file).setIgnoreLocalFileHeader(true).get()) {
            for (Enumeration<ZipArchiveEntry> entries = zip.getEntriesInPhysicalOrder(); entries.hasMoreElements(); ) {
                ZipArchiveEntry entry = entries.nextElement();
                if (entry.isDirectory()) {
                    continue;
                }
                files++;
                locked |= entry.getGeneralPurposeBit().usesEncryption();
                if (shown.size() < MAX_SHOWN) {
                    shown.add(new FilePreview.Packed(nameOf(entry), entry.getSize() < 0 ? null : entry.getSize()));
                }
            }
        } catch (IOException | RuntimeException e) {
            throw new PreviewException(Reason.BROKEN, "the zip could not be read", e);
        }
        return new FilePreview.Archive(shown, files, locked);
    }

    // UTF-8 표시 없이 만든 한국어 Windows zip 의 이름은 MS949 다 — 맥은 표시 없이 UTF-8 로 적는다.
    private static String nameOf(ZipArchiveEntry entry) {
        byte[] raw = entry.getRawName();
        if (raw == null) {
            return entry.getName();
        }
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(raw)).toString();
        } catch (CharacterCodingException e) {
            return new String(raw, MS949);
        }
    }

    /** 차례가 말하는 자리의 크기로 파일 수를 미리 어림한다 — 빈 파일 수백만 개를 적은 zip 이 메모리를 채우지 못하게. */
    private static void requireBounded(Path file) throws IOException {
        try (RandomAccessFile in = new RandomAccessFile(file.toFile(), "r")) {
            int tail = (int) Math.min(in.length(), 22 + 0xFFFF);
            byte[] end = new byte[tail];
            in.seek(in.length() - tail);
            in.readFully(end);
            for (int i = tail - 22; i >= 0; i--) {
                if (end[i] == 'P' && end[i + 1] == 'K' && end[i + 2] == 5 && end[i + 3] == 6) {
                    // 끝 표지 바로 앞까지가 차례다 — 표지가 말하는 시작 자리는 앞에 붙은 것이 있으면 틀릴 수 있어 견줄 뿐이다.
                    long starts = Integer.toUnsignedLong(ByteBuffer.wrap(end, i + 16, 4).order(ByteOrder.LITTLE_ENDIAN).getInt());
                    long directory = in.length() - tail + i - starts;
                    if (starts != 0xFFFFFFFFL && directory > (long) MAX_FILES * (DIRECTORY_HEAD_BYTES + 60)) {
                        throw new PreviewException(Reason.TOO_HEAVY, "the zip holds too many files to list");
                    }
                    return;
                }
            }
            throw new PreviewException(Reason.BROKEN, "not a zip");
        }
    }
}
