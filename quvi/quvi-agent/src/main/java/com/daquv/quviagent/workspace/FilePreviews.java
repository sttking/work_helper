package com.daquv.quviagent.workspace;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import org.apache.poi.EncryptedDocumentException;
import org.apache.poi.poifs.crypt.Decryptor;
import org.apache.poi.poifs.filesystem.DirectoryNode;
import org.apache.poi.poifs.filesystem.FileMagic;
import org.apache.poi.poifs.filesystem.POIFSFileSystem;
import org.apache.poi.util.LittleEndian;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.daquv.quviagent.workspace.DocumentConverter.Conversion;
import com.daquv.quviagent.workspace.DocumentConverter.Converted;
import com.daquv.quviagent.workspace.PreviewException.Reason;
import com.daquv.quviagent.workspace.fileextract.ExtractResult;
import com.daquv.quviagent.workspace.fileextract.FileTextExtractException;
import com.daquv.quviagent.workspace.fileextract.FileTextExtractor;

import lombok.extern.slf4j.Slf4j;

/**
 * 대화와 방의 문서를 내려받지 않고 볼 모양으로 — pdf 는 그대로, 워드·파워포인트는 {@link DocumentConverter} 가 만든 pdf, 엑셀은 시트,
 * 화면이 펼치기에 큰 그림은 줄인 사본, zip 은 든 파일의 차례.
 *
 * <p>계약: 누가 그 파일을 열 수 있는지는 부르는 쪽이 먼저 본다. 바꾼 결과는 디스크에 두지 않고 메모리에 잠깐만 둔다 — 원본보다 오래
 * 남는 사본을 만들지 않는다.
 */
@Slf4j
@Component
public class FilePreviews {

    private static final Set<String> KINDS = Set.of("pdf", "docx", "doc", "pptx", "ppt", "rtf", "xlsx", "xls",
            "png", "jpg", "jpeg", "gif", "webp", "zip");
    private static final String WORD_STREAM = "WordDocument";
    private static final String SLIDES_STREAM = "PowerPoint Document";
    private static final String SLIDES_USER_STREAM = "Current User";
    private static final int SLIDES_LOCKED = 0xF3D1C4DF;
    private static final int MAX_TEXT_CHARS = 500_000;
    // 읽는 라이브러리가 통째로 펼치는 형식(xls, 변환 없이 글만 뽑는 문서)의 상한 — 이 JVM 의 메모리를 지킨다.
    private static final long WHOLE_BYTES = 50L * 1024 * 1024;
    private static final int PDF_HEAD_BYTES = 1024;
    private static final long CACHE_BYTES = 64L * 1024 * 1024;
    private static final long CACHE_NANOS = TimeUnit.MINUTES.toNanos(10);
    private static final long QUEUE_SECONDS = 30;

    private final ObjectProvider<DocumentConverter> converter;
    private final FileTextExtractor texts;
    private final AttachmentCaps caps;
    private final Semaphore slots;
    private final Map<Key, CompletableFuture<Converted>> converting = new ConcurrentHashMap<>();
    private final Map<Key, Kept> kept = new LinkedHashMap<>(16, 0.75f, true);
    private long keptBytes;

    private record Key(Path file, long size, long modified) {
    }

    private record Kept(Converted made, long at) {
    }

    @Autowired
    public FilePreviews(ObjectProvider<DocumentConverter> converter, FileTextExtractor texts,
                        AttachmentCaps caps,
                        @Value("${quvi.agent.preview.concurrent:2}") int concurrent) {
        this.converter = converter;
        this.texts = texts;
        this.caps = caps;
        this.slots = new Semaphore(Math.max(1, concurrent), true);
    }

    /** 0 이면 상한이 없다. */
    public long maxFileBytes() {
        return caps.maxPreviewBytes();
    }

    /** @throws PreviewException 보일 수 없다 — 까닭이 든다 */
    public FilePreview of(Path file) throws IOException {
        String ext = WorkspaceFileKinds.extensionOf(file.getFileName().toString());
        if (!KINDS.contains(ext)) {
            throw new PreviewException(Reason.UNSUPPORTED, "no preview for this kind of file");
        }
        long max = maxFileBytes();
        if (max > 0 && Files.size(file) > max) {
            throw new PreviewException(Reason.TOO_LARGE, "the file is over the preview limit of " + max + " bytes");
        }
        try {
            return switch (ext) {
                case "pdf" -> pdf(file);
                case "docx", "doc", "rtf" -> document(file, wordsIn(file));
                case "pptx", "ppt" -> document(file, slidesIn(file));
                case "xlsx", "xls" -> sheets(file);
                case "zip" -> ZipListing.of(file);
                default -> picture(file);
            };
        } catch (EncryptedDocumentException e) {
            throw new PreviewException(Reason.LOCKED, "the file is password-protected", e);
        }
    }

    // pdf 의 암호와 깨진 쪽은 그리는 화면이 안다 — 여기서 풀어 보지 않는다.
    private static FilePreview pdf(Path file) throws IOException {
        byte[] head;
        try (InputStream in = Files.newInputStream(file)) {
            head = in.readNBytes(PDF_HEAD_BYTES);
        }
        if (!new String(head, StandardCharsets.ISO_8859_1).contains("%PDF-")) {
            throw new PreviewException(Reason.BROKEN, "not a PDF");
        }
        return new FilePreview.StoredPdf(file);
    }

    private static FilePreview picture(Path file) {
        try {
            ReducedImage made = ReducedImage.forScreen(file, WorkspaceImages.mediaType(file.getFileName().toString()));
            return new FilePreview.Picture(made.data(), made.mediaType());
        } catch (IOException e) {
            throw new PreviewException(Reason.TOO_HEAVY, "the image could not be made small enough to show", e);
        }
    }

    private static void requireReadableWhole(Path file) throws IOException {
        if (Files.size(file) > WHOLE_BYTES) {
            throw new PreviewException(Reason.TOO_HEAVY, "this kind of file is opened up to " + WHOLE_BYTES + " bytes");
        }
    }

    private FilePreview document(Path file, Conversion conversion) throws IOException {
        DocumentConverter place = converter.getIfAvailable();
        if (place == null) {
            if (conversion != Conversion.DOCX_TO_PDF && conversion != Conversion.PPTX_TO_PDF) {
                throw new PreviewException(Reason.UNAVAILABLE, "this deployment has no document converter");
            }
            return text(file, conversion == Conversion.DOCX_TO_PDF ? "docx" : "pptx");
        }
        Converted made = converted(place, file, conversion);
        return new FilePreview.Pdf(made.bytes(), made.missingFonts());
    }

    // 추출기는 확장자로 형식을 고른다 — 이름이 아니라 바이트가 말한 형식을 붙여 부른다.
    private FilePreview text(Path file, String format) throws IOException {
        requireReadableWhole(file);
        String name = file.getFileName().toString();
        ExtractResult result;
        try {
            result = texts.extract(WorkspaceFileKinds.extensionOf(name).equals(format) ? name : name + "." + format,
                    Files.readAllBytes(file));
        } catch (FileTextExtractException e) {
            throw new PreviewException(Reason.BROKEN, "the document could not be read", e);
        }
        if (result.text().isBlank()) {
            throw new PreviewException(Reason.UNAVAILABLE, "this deployment has no document converter");
        }
        boolean over = result.text().length() > MAX_TEXT_CHARS;
        // 추출기가 상한에서 멈추면 앞부분을 주고 extracted 를 내린다.
        boolean stopped = !result.extracted() && result.text().length() >= FileTextExtractor.DEFAULT_MIN_MEANINGFUL_CHARS;
        return new FilePreview.Text(over ? result.text().substring(0, MAX_TEXT_CHARS) : result.text(), over || stopped);
    }

    private FilePreview sheets(Path file) throws IOException {
        try {
            // 이름이 아니라 바이트로 가른다 — .xls 라는 이름의 xlsx 가 흔하다.
            if (magic(file) == FileMagic.OLE2 && !isEncryptedOoxml(file)) {
                requireReadableWhole(file);
                return SheetPreviews.xls(file);
            }
            requireOoxml(file);
            FilePreview.Sheets read = SheetPreviews.xlsx(file);
            DocumentConverter place = converter.getIfAvailable();
            if (place == null || read.sheets().stream().noneMatch(FilePreview.Sheet::formulas)) {
                return read;
            }
            return calculated(place, file, read);
        } catch (IllegalArgumentException e) {
            throw new PreviewException(Reason.TOO_HEAVY, "the workbook unfolds past the limit", e);
        } catch (EncryptedDocumentException | PreviewException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw new PreviewException(Reason.BROKEN, "the workbook could not be read", e);
        }
    }

    // 코드로 만든 xlsx 는 수식의 값 없이 저장돼 있을 수 있다. 계산하지 못하면 식 그대로 보인다.
    private FilePreview.Sheets calculated(DocumentConverter place, Path file, FilePreview.Sheets asStored) {
        Path copy = null;
        try {
            byte[] bytes = converted(place, file, Conversion.XLSX_CALCULATED).bytes();
            copy = Files.createTempFile("quring-preview-", ".xlsx");
            Files.write(copy, bytes);
            return SheetPreviews.xlsx(copy);
        } catch (IOException | RuntimeException e) {
            log.info("preview: formulas left as written: {}", e.toString());
            return asStored;
        } finally {
            if (copy != null) {
                try {
                    Files.deleteIfExists(copy);
                } catch (IOException e) {
                    log.debug("preview copy not removed: {}", e.toString());
                }
            }
        }
    }

    // ===== 변환 =====

    /** 같은 파일을 여럿이 함께 열어도 한 번만 바꾼다. */
    private Converted converted(DocumentConverter place, Path file, Conversion conversion) throws IOException {
        Key key = new Key(file.toAbsolutePath().normalize(), Files.size(file), Files.getLastModifiedTime(file).toMillis());
        Converted ready = kept(key);
        if (ready != null) {
            return ready;
        }
        CompletableFuture<Converted> mine = new CompletableFuture<>();
        CompletableFuture<Converted> theirs = converting.putIfAbsent(key, mine);
        if (theirs != null) {
            try {
                return theirs.join();
            } catch (CompletionException e) {
                throw e.getCause() instanceof PreviewException p ? p
                        : new PreviewException(Reason.FAILED, "the conversion failed", e);
            }
        }
        try {
            // 위에서 빈손으로 나온 뒤 자리를 잡기까지 앞사람이 다 바꾸고 떠났을 수 있다 — 떠나기 전에 두고 가므로 자리를 잡은 뒤에 보면 있다.
            Converted made = kept(key);
            if (made == null) {
                made = inTurn(place, file, conversion);
                keep(key, made);
            }
            mine.complete(made);
            return made;
        } catch (RuntimeException | Error e) {
            mine.completeExceptionally(e);
            throw e;
        } finally {
            converting.remove(key);
        }
    }

    private Converted inTurn(DocumentConverter place, Path file, Conversion conversion) {
        try {
            if (!slots.tryAcquire(QUEUE_SECONDS, TimeUnit.SECONDS)) {
                throw new PreviewException(Reason.BUSY, "too many documents are being opened");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PreviewException(Reason.FAILED, "interrupted", e);
        }
        try {
            return place.convert(file, conversion);
        } finally {
            slots.release();
        }
    }

    private synchronized Converted kept(Key key) {
        dropOld();
        Kept found = kept.get(key);
        return found == null ? null : found.made();
    }

    private synchronized void keep(Key key, Converted made) {
        dropOld();
        if (made.bytes().length > CACHE_BYTES / 2) {
            return;
        }
        Kept before = kept.put(key, new Kept(made, System.nanoTime()));
        keptBytes += made.bytes().length - (before == null ? 0 : before.made().bytes().length);
        for (Iterator<Kept> it = kept.values().iterator(); keptBytes > CACHE_BYTES && it.hasNext(); ) {
            keptBytes -= it.next().made().bytes().length;
            it.remove();
        }
    }

    private void dropOld() {
        long now = System.nanoTime();
        kept.values().removeIf(k -> {
            boolean old = now - k.at() > CACHE_NANOS;
            if (old) {
                keptBytes -= k.made().bytes().length;
            }
            return old;
        });
    }

    // ===== 바이트가 말하는 형식 =====

    private static FileMagic magic(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            return FileMagic.valueOf(in.readNBytes(PDF_HEAD_BYTES));
        }
    }

    // 이름이 아니라 바이트로 가른다 — .doc 라는 이름의 docx 나 RTF 가 흔하고, 변환기는 읽는 필터를 못 박아 부른다.
    private static Conversion wordsIn(Path file) throws IOException {
        return switch (magic(file)) {
            case OLE2 -> oldOffice(file, WORD_STREAM, Conversion.DOC_TO_PDF);
            case RTF -> Conversion.RTF_TO_PDF;
            default -> {
                requireOoxml(file);
                yield Conversion.DOCX_TO_PDF;
            }
        };
    }

    private static Conversion slidesIn(Path file) throws IOException {
        if (magic(file) == FileMagic.OLE2) {
            return oldOffice(file, SLIDES_STREAM, Conversion.PPT_TO_PDF);
        }
        requireOoxml(file);
        return Conversion.PPTX_TO_PDF;
    }

    private static Conversion oldOffice(Path file, String stream, Conversion conversion) throws IOException {
        try (POIFSFileSystem fs = new POIFSFileSystem(file.toFile(), true)) {
            DirectoryNode root = fs.getRoot();
            if (root.hasEntry(Decryptor.DEFAULT_POIFS_ENTRY) || isLockedOldOffice(root)) {
                throw new PreviewException(Reason.LOCKED, "the file is password-protected");
            }
            if (!root.hasEntry(stream)) {
                throw new PreviewException(Reason.BROKEN, "the content is not what the name says");
            }
            return conversion;
        } catch (PreviewException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw new PreviewException(Reason.BROKEN, "the document could not be read", e);
        }
    }

    // 옛 형식은 암호가 걸려도 그릇이 그대로라 안의 표시를 읽는다: 워드는 FIB 의 fEncrypted, 파워포인트는 CurrentUserAtom 의 headerToken.
    private static boolean isLockedOldOffice(DirectoryNode root) throws IOException {
        if (root.hasEntry(WORD_STREAM)) {
            byte[] fib = head(root, WORD_STREAM, 12);
            return fib.length == 12 && (fib[11] & 0x01) != 0;
        }
        if (root.hasEntry(SLIDES_USER_STREAM)) {
            byte[] user = head(root, SLIDES_USER_STREAM, 16);
            return user.length == 16 && LittleEndian.getInt(user, 12) == SLIDES_LOCKED;
        }
        return false;
    }

    private static byte[] head(DirectoryNode root, String stream, int bytes) throws IOException {
        try (InputStream in = root.createDocumentInputStream(stream)) {
            return in.readNBytes(bytes);
        }
    }

    private static void requireOoxml(Path file) throws IOException {
        FileMagic magic = magic(file);
        if (magic == FileMagic.OLE2 && isEncryptedOoxml(file)) {
            throw new PreviewException(Reason.LOCKED, "the file is password-protected");
        }
        if (magic != FileMagic.OOXML) {
            throw new PreviewException(Reason.BROKEN, "the content is not what the name says");
        }
    }

    // 암호 걸린 ooxml 은 zip 이 아니라 OLE2 에 싸인다.
    private static boolean isEncryptedOoxml(Path file) {
        try (POIFSFileSystem fs = new POIFSFileSystem(file.toFile(), true)) {
            return fs.getRoot().hasEntry(Decryptor.DEFAULT_POIFS_ENTRY);
        } catch (IOException | UncheckedIOException | IndexOutOfBoundsException | IllegalArgumentException e) {
            return false;
        }
    }
}
